package io.onedev.server.service.impl;

import static io.onedev.server.model.Agent.SORT_FIELDS;
import static io.onedev.server.search.entity.EntitySort.Direction.ASCENDING;

import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectStreamException;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;

import org.apache.commons.lang3.Strings;
import org.eclipse.jetty.websocket.api.Session;
import io.onedev.server.persistence.dao.Restrictions;
import org.hibernate.query.Query;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.base.Preconditions;
import com.google.common.base.Splitter;
import com.hazelcast.core.HazelcastInstance;

import io.onedev.agent.AgentData;
import io.onedev.agent.Message;
import io.onedev.agent.MessageTypes;
import io.onedev.agent.WebsocketUtils;
import io.onedev.agent.job.LogRequest;
import io.onedev.commons.loader.ManagedSerializedForm;
import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.cluster.ClusterService;
import io.onedev.server.event.Listen;
import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.event.agent.AgentConnected;
import io.onedev.server.event.agent.AgentDisconnected;
import io.onedev.server.event.entity.EntityPersisted;
import io.onedev.server.event.system.SystemStarting;
import io.onedev.server.model.Agent;
import io.onedev.server.model.AgentAttribute;
import io.onedev.server.model.AgentLastUsedDate;
import io.onedev.server.model.AgentToken;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.persistence.annotation.Transactional;
import io.onedev.server.persistence.dao.EntityCriteria;
import io.onedev.server.search.entity.EntityQuery;
import io.onedev.server.search.entity.EntitySort;
import io.onedev.server.service.AgentAttributeService;
import io.onedev.server.service.AgentService;
import io.onedev.server.service.AgentTokenService;
import io.onedev.server.util.QueryUtils;
import io.onedev.server.util.criteria.Criteria;
import io.onedev.server.validation.validator.AttributeNameValidator;

@Singleton
public class DefaultAgentService extends BaseEntityService<Agent> implements AgentService, Serializable {

	private static final Logger logger = LoggerFactory.getLogger(DefaultAgentService.class);

	@Inject
	private AgentAttributeService attributeManager;

	@Inject
	private AgentTokenService tokenService;

	@Inject
	private ListenerRegistry listenerRegistry;

	@Inject
	private TransactionService transactionService;

	@Inject
	private ClusterService clusterService;
	
	private final String agentVersion;
	
	private final Collection<String> agentLibs;
	
	private final Map<Long, Session> agentSessions = new ConcurrentHashMap<>();
	
	private volatile Map<Long, String> agentServers;
	
	private volatile Map<String, String> osNames;
	
	private volatile Map<String, String> osArchs;
	
	@Inject
	public DefaultAgentService() {
		agentLibs = new HashSet<>();
		try (InputStream is = Agent.class.getClassLoader().getResourceAsStream("META-INF/onedev-agent.properties")) {
			Properties props = new Properties();
			props.load(is);
			for (String dependency: Splitter.on(';').omitEmptyStrings().split(props.getProperty("dependencies")))  
				agentLibs.add(Strings.CS.replace(dependency, ":", "-") + ".jar");
			agentVersion = props.getProperty("version");
			agentLibs.add(props.getProperty("id") + "-" + agentVersion + ".jar");
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	public Object writeReplace() throws ObjectStreamException {
		return new ManagedSerializedForm(AgentService.class);
	}
	
	@Sessional
	@Listen
	public void on(SystemStarting event) {
		HazelcastInstance hazelcastInstance = clusterService.getHazelcastInstance(); 
		
		// Use replicated map for resource allocation performance
		agentServers = hazelcastInstance.getReplicatedMap("agentServers");
		osNames = hazelcastInstance.getMap("agentOsNames");
		osArchs = hazelcastInstance.getMap("agentOsArchs");
		
		var cacheInited = clusterService.getAtomicLong("agentCacheInited");
		clusterService.initWithLead(cacheInited, () -> {
			Query<Object[]> query = dao.getSession().createQuery(String.format("select %s, %s from Agent",
					Agent.PROP_OS_NAME, Agent.PROP_OS_ARCH), Object[].class);
			for (Object[] row: query.list()) {
				osNames.put((String) row[0], (String) row[0]);
				osArchs.put((String) row[1], (String) row[1]);
			}
			return 1L;
		});
	}
	
	@Transactional
	@Listen
	public void on(EntityPersisted event) {
		if (event.getEntity() instanceof Agent) {
			var agent = (Agent) event.getEntity();
			String osName = agent.getOsName();
			String osArch = agent.getOsArch();
			transactionService.runAfterCommit(() -> {
				osNames.put(osName, osName);
				osArchs.put(osArch, osArch);
			});
		}
	}
	
	@Override
	public String getAgentVersion() {
		return agentVersion;
	}

	@Override
	public Collection<String> getAgentLibs() {
		return agentLibs;
	}

	@Transactional
	@Override
	public Long agentConnected(AgentData data, Session session) {
		for (String attributeName: data.getAttributes().keySet()) {
			if (!AttributeNameValidator.PATTERN.matcher(attributeName).matches()) {
				throw new ExplicitException("Attribute '" + attributeName + "' should start and end with "
						+ "alphanumeric or underscore. Only alphanumeric, underscore, dash, space and "
						+ "dot are allowed in the middle.");
			} else if (Agent.ALL_FIELDS.contains(attributeName)) { 
				throw new ExplicitException("Attribute '" + attributeName + "' is reserved");
			}
		}
		
		AgentToken token = Preconditions.checkNotNull(tokenService.find(data.getToken()));
		Agent agent = findByToken(token);
		if (agent == null) {
			agent = new Agent();
			agent.setToken(token);
			agent.setOsName(data.getOsInfo().getOsName());
			agent.setOsVersion(data.getOsInfo().getOsVersion());
			agent.setOsArch(data.getOsInfo().getOsArch());
			agent.setName(data.getName());
			agent.setCpuCount(data.getCpus());
			agent.setIpAddress(data.getIpAddress());

			AgentLastUsedDate lastUsedDate = new AgentLastUsedDate();
			agent.setLastUsedDate(lastUsedDate);
			dao.persist(lastUsedDate);
			dao.persist(agent);
			
			for (Map.Entry<String, String> entry: data.getAttributes().entrySet()) {
				AgentAttribute attribute = new AgentAttribute();
				attribute.setAgent(agent);
				attribute.setName(entry.getKey());
				attribute.setValue(entry.getValue());
				attributeManager.create(attribute);
				agent.getAttributes().add(attribute);
			}
		} else if (agentSessions.containsKey(agent.getId())) {
			throw new ExplicitException("Token already used by another agent");
		} else {
			agent.setName(data.getName());
			agent.setOsName(data.getOsInfo().getOsName());
			agent.setOsVersion(data.getOsInfo().getOsVersion());
			agent.setOsArch(data.getOsInfo().getOsArch());
			agent.setIpAddress(data.getIpAddress());
			agent.setCpuCount(data.getCpus());
			dao.persist(agent);

			// A recreated container may have lost attributes configured on the server.
			var attributes = agent.getAttributeMap();
			attributes.putAll(data.getAttributes());
			attributeManager.syncAttributes(agent, attributes);
			if (!attributes.equals(data.getAttributes()))
				sendAttributes(session, attributes);
		}

		agentServers.put(agent.getId(), clusterService.getLocalServerAddress());
		Session prevSession = agentSessions.put(agent.getId(), session);
		if (prevSession != null) {
			try {
				prevSession.disconnect();
			} catch (RuntimeException ignored) {
			}
		}
		
		listenerRegistry.post(new AgentConnected(agent));
		
		return agent.getId();
	}

	@Transactional
	@Override
	public void agentDisconnected(Long agentId) {
		agentServers.remove(agentId);
		agentSessions.remove(agentId);
		Agent agent = get(agentId);
		if (agent != null) 
			listenerRegistry.post(new AgentDisconnected(agent));
	}

	private void removeReferences(Agent agent) {
		var query = getSession().createMutationQuery("update Build set agent=null where agent=:agent");
		query.setParameter("agent", agent);
		query.executeUpdate();
	}
	
	@Sessional
	@Override
	public Agent findByName(String name) {
		EntityCriteria<Agent> criteria = newCriteria();
		criteria.add(Restrictions.eq(Agent.PROP_NAME, name));
		criteria.setCacheable(true);
		return find(criteria);
	}
	
	@Nullable
	@Sessional
	@Override
	public Agent findByToken(AgentToken token) {
		var criteria = newCriteria();
		criteria.add(Restrictions.eq(Agent.PROP_TOKEN, token));
		return find(criteria);
	}

	@Override
	public String getAgentServer(Long agentId) {
		return agentServers.get(agentId);
	}
	
	@Override
	public Collection<Long> getOnlineAgents() {
		var onlineAgents = new HashSet<Long>();
		for (var entry: agentServers.entrySet()) {
			if (clusterService.getServer(entry.getValue(), false) != null)
				onlineAgents.add(entry.getKey());
		}
		return onlineAgents;
	}

	@Sessional
	@Override
	public Collection<String> getOsNames() {
		return osNames.keySet();
	}
	
	@Sessional
	@Override
	public Collection<String> getOsArchs() {
		return osArchs.keySet();
	}
	
	private CriteriaQuery<Agent> buildCriteriaQuery(org.hibernate.Session session, EntityQuery<Agent> query) {
		CriteriaBuilder builder = session.getCriteriaBuilder();
		CriteriaQuery<Agent> criteriaQuery = builder.createQuery(Agent.class);
		Root<Agent> root = criteriaQuery.from(Agent.class);
		criteriaQuery.select(root);

		if (query.getCriteria() != null)
			criteriaQuery.where(query.getCriteria().getPredicate(null, criteriaQuery, root, builder));

		List<jakarta.persistence.criteria.Order> orders = new ArrayList<>();
		for (EntitySort sort: query.getSorts()) {
			if (sort.getDirection() == ASCENDING)
				orders.add(builder.asc(QueryUtils.getPath(root, SORT_FIELDS.get(sort.getField()).getProperty())));
			else
				orders.add(builder.desc(QueryUtils.getPath(root, SORT_FIELDS.get(sort.getField()).getProperty())));
		}

		if (orders.isEmpty())
			orders.add(builder.asc(QueryUtils.getPath(root, Agent.PROP_NAME)));
		criteriaQuery.orderBy(orders);
		
		return criteriaQuery;
	}
	
	@Sessional
	@Override
	public List<Agent> query(EntityQuery<Agent> query, int firstResult, int maxResults) {
		CriteriaQuery<Agent> criteriaQuery = buildCriteriaQuery(getSession(), query);
		Query<Agent> hibernateQuery = getSession().createQuery(criteriaQuery);
		hibernateQuery.setFirstResult(firstResult);
		hibernateQuery.setMaxResults(maxResults);
		hibernateQuery.setCacheable(true);
		return hibernateQuery.getResultList();
	}

	@Sessional
	@Override
	public int count(Criteria<Agent> criteria) {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<Long> criteriaQuery = builder.createQuery(Long.class);
		Root<Agent> root = criteriaQuery.from(Agent.class);
		
		if (criteria != null)
			criteriaQuery.where(criteria.getPredicate(null, criteriaQuery, root, builder));

		criteriaQuery.select(builder.count(root));
		return getSession().createQuery(criteriaQuery).uniqueResult().intValue();
	}

	@Sessional
	@Override
	public void restart(Agent agent) {
		Long agentId = agent.getId();
		String agentName = agent.getName();
		String server = agentServers.get(agentId);
		if (server != null) {
			clusterService.submitToServer(server, () -> {
				try {
					Session session = agentSessions.get(agentId);
					if (session != null)
						new Message(MessageTypes.RESTART, new byte[0]).sendBy(session);
				} catch (Throwable e) {
					logger.error("Error restarting agent '" + agentName + "'", e);
				}
				return null;
			});
		}
	}

	@Override
	public void disconnect(Long agentId) {
		String server = agentServers.get(agentId);
		if (server != null) {
			clusterService.submitToServer(server, () -> {
				try {
					Session session = agentSessions.get(agentId);
					if (session != null)
						session.disconnect();
				} catch (Throwable e) {
					logger.error("Error disconnecting agent with id '" + agentId + "'", e);
				}
				return null;
			});
		}
	}

	@Transactional
	@Override
	public void delete(Agent agent) {
		Long agentId = agent.getId();
		String agentName = agent.getName();
		
		var token = agent.getToken();
		removeReferences(agent);
		dao.remove(agent);
		dao.remove(agent.getLastUsedDate());
		
		transactionService.runAfterCommit(() -> {
			String server = agentServers.remove(agentId);
			if (server != null) {
				clusterService.submitToServer(server, () -> {
					try {
						Session prevSession = agentSessions.remove(agentId);
						if (prevSession != null) {
							new Message(MessageTypes.STOP, new byte[0]).sendBy(prevSession);
							prevSession.disconnect();
						}
					} catch (Throwable e) {
						logger.error("Error disconnecting agent '" + agentName + "'", e);						
					}
					return null;
				});
			}
		});
		dao.remove(token);
	}
	
	@Transactional
	@Override
	public void pause(Agent agent) {
		agent.setPaused(true);
		dao.persist(agent);
	}

	@Transactional
	@Override
	public void resume(Agent agent) {
		agent.setPaused(false);
		dao.persist(agent);
	}

	private static void sendAttributes(Session session, Map<String, String> attributes) {
		new Message(MessageTypes.UPDATE_ATTRIBUTES, (Serializable) attributes).sendBy(session);
	}

	@Override
	public void attributesUpdated(Agent agent) {
		Long agentId = agent.getId();
		String agentName = agent.getName();
		var attributes = agent.getAttributeMap();
		String server = agentServers.get(agentId);
		if (server != null) {
			clusterService.submitToServer(server, () -> {
				try {
					Session session = agentSessions.get(agentId);
					if (session != null)
						sendAttributes(session, attributes);
				} catch (Throwable e) {
					logger.error("Error updating attributes of agent '" + agentName + "'", e);
				}
				return null;
			});
		}
	}

	@Override
	public List<String> getAgentLog(Agent agent) {
		Long agentId = agent.getId();
		String server = agentServers.get(agentId);
		if (server != null) {
			return clusterService.runOnServer(server, () -> {
				Session session = agentSessions.get(agentId);
				if (session != null) {
					try {
						return WebsocketUtils.call(session, new LogRequest());
					} catch (InterruptedException | TimeoutException e) {
						throw new RuntimeException(e);
					}
				} else { 
					return new ArrayList<>();
				}
			});
		} else { 
			return new ArrayList<>();
		}
	}

	@Override
	public Session getAgentSession(Long agentId) {
		return agentSessions.get(agentId);
	}

}
