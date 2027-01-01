package io.onedev.server.service.impl;

import static io.onedev.commons.utils.LockUtils.read;
import static io.onedev.commons.utils.LockUtils.write;
import static io.onedev.k8shelper.KubernetesHelper.BEARER;
import static io.onedev.k8shelper.KubernetesHelper.checkStatus;
import static io.onedev.server.model.Build.ARTIFACTS_DIR;
import static io.onedev.server.model.Build.LOG_DIR;
import static io.onedev.server.model.Build.PROP_FINISH_DATE;
import static io.onedev.server.model.Build.PROP_FINISH_TIME_GROUPS;
import static io.onedev.server.model.Build.PROP_PENDING_DURATION;
import static io.onedev.server.model.Build.PROP_RUNNING_DURATION;
import static io.onedev.server.model.Build.PROP_STATUS;
import static io.onedev.server.model.Build.SORT_FIELDS;
import static io.onedev.server.model.Build.getArtifactsLockName;
import static io.onedev.server.model.Build.getLogLockName;
import static io.onedev.server.model.Build.getProjectRelativeDirPath;
import static io.onedev.server.model.Build.Status.SUCCESSFUL;
import static io.onedev.server.model.Project.BUILDS_DIR;
import static io.onedev.server.model.Project.SHARE_TEST_DIR;
import static io.onedev.server.search.entity.EntitySort.Direction.ASCENDING;
import static io.onedev.server.util.IOUtils.BUFFER_SIZE;
import static io.onedev.server.util.SiteSyncUtils.isVersionFile;
import static jakarta.ws.rs.core.HttpHeaders.AUTHORIZATION;
import static java.lang.Long.valueOf;
import static java.util.Arrays.asList;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectStreamException;
import java.io.OutputStream;
import java.io.Serializable;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import io.onedev.server.model.*;
import org.apache.commons.lang3.tuple.ImmutablePair;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.shiro.subject.Subject;
import org.eclipse.jgit.lib.AnyObjectId;
import org.eclipse.jgit.lib.ObjectId;
import org.glassfish.jersey.client.ClientProperties;
import org.hibernate.Session;
import org.hibernate.query.Query;
import org.hibernate.query.sqm.tree.domain.SqmPath;
import org.jspecify.annotations.Nullable;
import org.quartz.CronScheduleBuilder;
import org.quartz.ScheduleBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.base.Preconditions;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;

import io.onedev.commons.loader.ManagedSerializedForm;
import io.onedev.commons.utils.ExplicitException;
import io.onedev.commons.utils.FileUtils;
import io.onedev.commons.utils.match.PathMatcher;
import io.onedev.commons.utils.match.WildcardUtils;
import io.onedev.server.OneDev;
import io.onedev.server.StorageService;
import io.onedev.server.cluster.ClusterService;
import io.onedev.server.data.DataService;
import io.onedev.server.event.Listen;
import io.onedev.server.event.entity.EntityPersisted;
import io.onedev.server.event.entity.EntityRemoved;
import io.onedev.server.event.system.SystemStarting;
import io.onedev.server.event.system.SystemStopping;
import io.onedev.server.git.service.GitService;
import io.onedev.server.model.Build.Status;
import io.onedev.server.model.support.build.BuildPreservation;
import io.onedev.server.persistence.SequenceGenerator;
import io.onedev.server.persistence.SessionService;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.persistence.annotation.Transactional;
import io.onedev.server.persistence.dao.EntityCriteria;
import io.onedev.server.persistence.dao.MatchMode;
import io.onedev.server.persistence.dao.Order;
import io.onedev.server.persistence.dao.Restrictions;
import io.onedev.server.replica.BuildStorageSyncer;
import io.onedev.server.search.entity.EntityQuery;
import io.onedev.server.search.entity.EntitySort;
import io.onedev.server.search.entity.build.BuildQuery;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.security.permission.AccessProject;
import io.onedev.server.service.BuildLabelService;
import io.onedev.server.service.BuildParamService;
import io.onedev.server.service.BuildService;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.UserService;
import io.onedev.server.taskschedule.SchedulableTask;
import io.onedev.server.taskschedule.TaskScheduler;
import io.onedev.server.util.IOUtils;
import io.onedev.server.util.ProjectBuildStatusStat;
import io.onedev.server.util.ProjectScope;
import io.onedev.server.util.QueryUtils;
import io.onedev.server.util.StatusInfo;
import io.onedev.server.util.artifact.ArtifactInfo;
import io.onedev.server.util.artifact.DirectoryInfo;
import io.onedev.server.util.artifact.FileInfo;
import io.onedev.server.util.concurrent.BatchWorkExecutionService;
import io.onedev.server.util.concurrent.BatchWorker;
import io.onedev.server.util.concurrent.Prioritized;
import io.onedev.server.util.criteria.Criteria;
import io.onedev.server.util.facade.BuildFacade;
import io.onedev.server.web.util.StatsGroup;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Selection;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.client.Invocation;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;

@Singleton
public class DefaultBuildService extends BaseEntityService<Build> implements BuildService, SchedulableTask, Serializable {

	private static final int STATUS_QUERY_BATCH = 500;

	private static final int REF_QUERY_BATCH = 100;
	
	private static final int CLEANUP_BATCH = 5000;

	private static final int HOUSE_KEEPING_PRIORITY = 50;
	
	private static final Logger logger = LoggerFactory.getLogger(DefaultBuildService.class);
	
	@Inject
	private BuildParamService buildParamService;
		
	@Inject
	private ProjectService projectService;
	
	@Inject
	private TaskScheduler taskScheduler;
	
	@Inject
	private SessionService sessionService;
	
	@Inject
	private TransactionService transactionService;
	
	@Inject
	private BuildLabelService labelService;
	
	@Inject
	private ClusterService clusterService;
	
	@Inject
	private StorageService storageService;

	@Inject
	private UserService userService;

	@Inject
	private BatchWorkExecutionService batchWorkExecutionService;
	
	@Inject
	private Set<BuildStorageSyncer> storageSyncers;
	
	@Inject
	private DataService dataService;

	private SequenceGenerator numberGenerator;
	
	private volatile IMap<Long, BuildFacade> cache;
	
	private volatile IMap<Long, Collection<String>> jobNames;
	
	private volatile String taskId;

	private synchronized SequenceGenerator getNumberGenerator() {
		if (numberGenerator == null)
			numberGenerator = new SequenceGenerator(Build.class, ProjectNumberCounter.PROP_NEXT_BUILD_NUMBER, clusterService, dao, dataService);
		return numberGenerator;
	}

	public Object writeReplace() throws ObjectStreamException {
		return new ManagedSerializedForm(BuildService.class);
	}
	
	@Sessional
	@Override
	public Build find(Project project, long number) {
		EntityCriteria<Build> criteria = newCriteria();
		criteria.add(Restrictions.eq(Build.PROP_NUMBER_SCOPE, project.getForkRoot()));
		criteria.add(Restrictions.eq(Build.PROP_NUMBER, number));
		criteria.setCacheable(true);
		return find(criteria);
	}
	
	@Sessional
	@Override
	public Build findLatest(Project project, String jobName, @Nullable String refNamePattern) {
		if (refNamePattern == null) {
			var criteria = newCriteria();
			criteria.add(Restrictions.eq(Build.PROP_PROJECT, project));
			criteria.add(Restrictions.eq(Build.PROP_JOB_NAME, jobName));
			criteria.addOrder(Order.desc(Build.PROP_NUMBER));
			criteria.setCacheable(true);
			return find(criteria);
		}

		// SQL may ignore case or match across path segments. Check candidates newest first
		// with the same matcher as branch and tag protections, in batches to limit memory use.
		record Candidate(Long id, long number, String refName) {}
		var builder = getSession().getCriteriaBuilder();
		var query = builder.createQuery(Candidate.class);
		var root = query.from(Build.class);
		var number = root.<Long>get(Build.PROP_NUMBER);
		var refName = root.<String>get(Build.PROP_REF_NAME);
		query.select(builder.construct(Candidate.class, root.get(Build.PROP_ID), number, refName));
		query.orderBy(builder.desc(number));

		var filter = builder.and(builder.equal(root.get(Build.PROP_PROJECT), project),
				builder.equal(root.get(Build.PROP_JOB_NAME), jobName));
		if (PathMatcher.isPattern(refNamePattern) || refNamePattern.endsWith("/"))
			filter = builder.and(filter, builder.like(refName, QueryUtils.getPathLikePattern(refNamePattern), '\\'));
		else
			filter = builder.and(filter, builder.equal(refName, refNamePattern));
		query.where(filter);
		while (true) {
			var candidates = getSession().createQuery(query).setMaxResults(REF_QUERY_BATCH).list();
			for (var candidate : candidates) {
				if (WildcardUtils.matchPath(refNamePattern, candidate.refName()))
					return load(candidate.id());
			}
			if (candidates.size() < REF_QUERY_BATCH)
				return null;
			query.where(filter, builder.lessThan(number, candidates.get(candidates.size() - 1).number()));
		}
	}

	@Transactional
	@Override
	public void update(Build build) {
		Preconditions.checkState(!build.isNew());
		dao.persist(build);
	}
	
	@Transactional
	@Listen
	public void on(EntityPersisted event) {
		if (event.getEntity() instanceof Build build) {
            BuildFacade facade = build.getFacade();
			String jobName = build.getJobName();
			transactionService.runAfterCommit(() -> {
				cache.put(facade.getId(), facade);
				populateJobNames(facade.getProjectId(), jobName);
			});
		}
	}
	
	@Transactional
	@Listen
	public void on(EntityRemoved event) {
		if (event.getEntity() instanceof Project project) {
            if (project.getForkRoot().equals(project))
				transactionService.runAfterCommit(() -> getNumberGenerator().removeNextSequence(project));
			
			Long projectId = project.getId();
			transactionService.runAfterCommit(() -> {
				cache.removeAll(entry -> entry.getValue().getProjectId().equals(projectId));
				jobNames.remove(projectId);
			});
		} else if (event.getEntity() instanceof Build build) {
            Long projectId = build.getProject().getId();
			Long buildId = build.getProject().getId();
			Long buildNumber = build.getNumber();

			String projectServer = projectService.getActiveServer(projectId, false);
			
			transactionService.runAfterCommit(() -> {
				cache.remove(buildId);
				if (projectServer != null) {
					clusterService.submitToServer(projectServer, () -> {
						try {
							var buildDir = getBuildDir(projectId, buildNumber);
							FileUtils.deletePath(buildDir);
							projectService.directoryModified(projectId, buildDir.getParentFile());
						} catch (Throwable e) {
							var message = "Error deleting build storage directory (project id: %d, build number: %d)"
									.formatted(projectId, buildNumber);
							logger.error(message, e);
						}
						return null;
					});

				}
			});
		}
	}

	@Sessional
	@Override
	public Collection<Build> query(Project project, ObjectId commitId) {
		return query(project, commitId, null);
	}
	
	@Sessional
	@Override
	public Collection<Build> query(Project project, ObjectId commitId, String jobName) {
		return query(project, commitId, jobName, null, null, null, new HashMap<>());
	}
	
	@Sessional
	@Override
	public Collection<Build> query(Project project, ObjectId commitId, String jobName, String refName, 
								   Optional<PullRequest> request, Optional<Issue> issue, 
								   Map<String, List<String>> params) {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<Build> query = builder.createQuery(Build.class);
		Root<Build> root = query.from(Build.class);
		
		List<Predicate> predicates = new ArrayList<>();
		predicates.add(builder.equal(root.get(Build.PROP_PROJECT), project));
		predicates.add(builder.equal(root.get(Build.PROP_COMMIT_HASH), commitId.name()));
		if (jobName != null)
			predicates.add(builder.equal(root.get(Build.PROP_JOB_NAME), jobName));
		if (refName != null)
			predicates.add(builder.equal(root.get(Build.PROP_REF_NAME), refName));

		if (request != null) {
			if (request.isPresent())
				predicates.add(builder.equal(root.get(Build.PROP_PULL_REQUEST), request.get()));
			else
				predicates.add(builder.isNull(root.get(Build.PROP_PULL_REQUEST)));
		}

		if (issue != null) {
			if (issue.isPresent())
				predicates.add(builder.equal(root.get(Build.PROP_ISSUE), issue.get()));
			else
				predicates.add(builder.isNull(root.get(Build.PROP_ISSUE)));
		}
		
		var paramPredicate = getPredicate(root, builder, params);
		if (paramPredicate != null)
			predicates.add(paramPredicate);
		
		query.where(predicates.toArray(new Predicate[0]));
		return getSession().createQuery(query).list();
	}

	@Sessional
	@Override
	public Build findPreviousSuccessfulSimilar(Build build) {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<Build> query = builder.createQuery(Build.class);
		Root<Build> root = query.from(Build.class);
		
		List<Predicate> predicates = new ArrayList<>();
		predicates.add(builder.equal(root.get(Build.PROP_PROJECT), build.getProject()));
		predicates.add(builder.equal(root.get(Build.PROP_JOB_NAME), build.getJobName()));
		predicates.add(builder.equal(root.get(Build.PROP_STATUS), Build.Status.SUCCESSFUL));
		predicates.add(builder.lessThan(root.get(Build.PROP_NUMBER), build.getNumber()));
		
		var paramPredicate = getPredicate(root, builder, build.getParamMap());
		if (paramPredicate != null)
			predicates.add(paramPredicate);
		
		query.where(predicates.toArray(new Predicate[0]));
		query.orderBy(builder.desc(root.get(Build.PROP_NUMBER)));

		return getSession().createQuery(query)
				.setFirstResult(0)
				.setMaxResults(1)
				.uniqueResult();
	}

	@SuppressWarnings("unchecked")
	@Sessional
	@Override
	public Map<Long, Long> queryUnfinished() {
		Query<?> query = getSession().createQuery("select id, project.id from Build where "
				+ "status=:waiting or status=:pending or status=:running order by submitDate", Object[].class);
		query.setParameter("waiting", Build.Status.WAITING);
		query.setParameter("pending", Build.Status.PENDING);
		query.setParameter("running", Build.Status.RUNNING);
		
		Map<Long, Long> result = new LinkedHashMap<>();
		for (Object[] fields: (List<Object[]>)query.list()) 
			result.put((Long)fields[0], (Long)fields[1]);
		return result;
	}

	@Sessional
	@Override
	public Collection<Build> queryUnfinished(Project project, String jobName, @Nullable String refName, 
											 @Nullable Optional<PullRequest> request, @Nullable Optional<Issue> issue, 
											 Map<String, List<String>> params) {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<Build> query = builder.createQuery(Build.class);
		Root<Build> root = query.from(Build.class);
		
		List<Predicate> predicates = new ArrayList<>();
		predicates.add(builder.or(
				builder.equal(root.get(Build.PROP_STATUS), Build.Status.PENDING),
				builder.equal(root.get(Build.PROP_STATUS), Build.Status.RUNNING),
				builder.equal(root.get(Build.PROP_STATUS), Build.Status.WAITING)));
		predicates.add(builder.equal(root.get(Build.PROP_PROJECT), project));
		predicates.add(builder.equal(root.get(Build.PROP_JOB_NAME), jobName));
		
		if (refName != null)
			predicates.add(builder.equal(root.get(Build.PROP_REF_NAME), refName));

		if (request != null) {
			if (request.isPresent())
				predicates.add(builder.equal(root.get(Build.PROP_PULL_REQUEST), request.get()));
			else
				predicates.add(builder.isNull(root.get(Build.PROP_PULL_REQUEST)));
		}
		if (issue != null) {
			if (issue.isPresent())
				predicates.add(builder.equal(root.get(Build.PROP_ISSUE), issue.get()));
			else
				predicates.add(builder.isNull(root.get(Build.PROP_ISSUE)));
		}
			
		var paramPredicate = getPredicate(root, builder, params);
		if (paramPredicate != null)
			predicates.add(paramPredicate);

		query.where(predicates.toArray(new Predicate[0]));
		return getSession().createQuery(query).list();
	}
	
	@Nullable
	private Predicate getPredicate(From<Build, Build> root, CriteriaBuilder builder, Map<String, List<String>> params) {
		if (!params.isEmpty()) {
			// Create a single exists subquery to check if build has all required params with same name and values
			var subquery = builder.createQuery().subquery(Long.class);
			var paramRoot = subquery.from(BuildParam.class);
			subquery.select(builder.count(paramRoot));
			
			List<Predicate> paramPredicates = new ArrayList<>();
			int expectedParamCount = 0;
			
			for (Map.Entry<String, List<String>> entry: params.entrySet()) {
				if (!entry.getValue().isEmpty()) {
					for (String value: entry.getValue()) {
						paramPredicates.add(builder.and(
							builder.equal(paramRoot.get(BuildParam.PROP_NAME), entry.getKey()),
							builder.equal(paramRoot.get(BuildParam.PROP_VALUE), value)
						));
						expectedParamCount++;
					}
				} else {
					paramPredicates.add(builder.and(
						builder.equal(paramRoot.get(BuildParam.PROP_NAME), entry.getKey()),
						builder.isNull(paramRoot.get(BuildParam.PROP_VALUE))
					));
					expectedParamCount++;
				}
			}
			
			subquery.where(
				builder.equal(paramRoot.get(BuildParam.PROP_BUILD), root),
				builder.or(paramPredicates.toArray(new Predicate[0]))
			);
			
			// Check that the count of matching params equals the expected count
			return builder.equal(subquery, (long) expectedParamCount);
		} else {
			return null;
		}
	}
	
	@Sessional
	@Override
	public List<Build> query(Subject subject, Project project, String fuzzyQuery, int count) {

        EntityCriteria<Build> criteria = newCriteria();
		criteria.add(Restrictions.eq(Build.PROP_PROJECT, project));
		
		if (!fuzzyQuery.isEmpty()) {
			try {
				long buildNumber = Long.parseLong(fuzzyQuery);
				criteria.add(Restrictions.eq(Build.PROP_NUMBER, buildNumber));
			} catch (NumberFormatException e) {
				criteria.add(Restrictions.or(
						Restrictions.ilike(Build.PROP_VERSION, fuzzyQuery, MatchMode.ANYWHERE),
						Restrictions.ilike(Build.PROP_JOB_NAME, fuzzyQuery, MatchMode.ANYWHERE)));
			}
		}

		criteria.addOrder(Order.desc(Build.PROP_PROJECT));
		criteria.addOrder(Order.desc(Build.PROP_NUMBER));

        return new ArrayList<>(query(criteria, 0, count));
	}
	
	@Sessional
	@Override
	public List<String> queryVersions(Subject subject, Project project, String matchWith, int count) {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<String> criteriaQuery = builder.createQuery(String.class);
		Root<Build> root = criteriaQuery.from(Build.class);
		criteriaQuery.select(root.get(Build.PROP_VERSION)).distinct(true);
		
		Collection<Predicate> predicates = getPredicates(subject, project, root, builder);
		predicates.add(builder.like(
				builder.lower(root.get(Build.PROP_VERSION)), 
				"%" + matchWith.toLowerCase() + "%"));
		criteriaQuery.where(predicates.toArray(new Predicate[0]));
		criteriaQuery.orderBy(builder.asc(root.get(Build.PROP_VERSION)));

		Query<String> query = getSession().createQuery(criteriaQuery);
		query.setFirstResult(0);
		query.setMaxResults(count);
		
		return query.getResultList();
	}

	@Sessional
	@Override
	public Map<Integer, Pair<Integer, Integer>> queryDurationStats(Subject subject, Project project, 
				Criteria<Build> buildCriteria, Date startDate, Date endDate, StatsGroup group) {
		CriteriaBuilder builder = dao.getSession().getCriteriaBuilder();
		CriteriaQuery<Object[]> criteriaQuery = builder.createQuery(Object[].class);
		Root<Build> root = criteriaQuery.from(Build.class);

        var predicates = new ArrayList<Predicate>(asList(getPredicates(subject, project, buildCriteria, criteriaQuery, root, builder)));
		predicates.add(builder.equal(root.get(PROP_STATUS), SUCCESSFUL));
		predicates.add(builder.isNotNull(root.get(PROP_PENDING_DURATION)));
		predicates.add(builder.isNotNull(root.get(PROP_RUNNING_DURATION)));
		if (startDate != null)
			predicates.add(builder.greaterThanOrEqualTo(root.get(PROP_FINISH_DATE), startDate));
		if (endDate != null)
			predicates.add(builder.lessThanOrEqualTo(root.get(PROP_FINISH_DATE), endDate));
		criteriaQuery.where(predicates.toArray(new Predicate[0]));
		var groupPath = group.getPath(root.get(PROP_FINISH_TIME_GROUPS));
		criteriaQuery.groupBy(groupPath);

		criteriaQuery.select(builder.array(
				groupPath,
				builder.avg(root.get(PROP_PENDING_DURATION)),
				builder.avg(root.get(PROP_RUNNING_DURATION))));

		Map<Integer, Pair<Integer, Integer>> stats = new HashMap<>();
		for (var result: getSession().createQuery(criteriaQuery).getResultList()) {
			var pendingDuration = ((Double)result[1])/1000;
			var runningDuration = ((Double)result[2])/1000;
			stats.put((int)result[0], new ImmutablePair<>((int)pendingDuration, (int)runningDuration));
		}
		return stats;
	}

	@Sessional
	@Override
	public Map<Integer, Integer> queryFrequencyStats(Subject subject, Project project, 
				Criteria<Build> buildCriteria, Date startDate, Date endDate, StatsGroup group) {
		CriteriaBuilder builder = dao.getSession().getCriteriaBuilder();
		CriteriaQuery<Object[]> criteriaQuery = builder.createQuery(Object[].class);
		Root<Build> root = criteriaQuery.from(Build.class);

		var predicates = new ArrayList<Predicate>(asList(getPredicates(subject, project, buildCriteria, criteriaQuery, root, builder)));
		predicates.add(builder.isNotNull(root.get(PROP_FINISH_DATE)));
		if (startDate != null)
			predicates.add(builder.greaterThanOrEqualTo(root.get(PROP_FINISH_DATE), startDate));
		if (endDate != null)
			predicates.add(builder.lessThanOrEqualTo(root.get(PROP_FINISH_DATE), endDate));
		criteriaQuery.where(predicates.toArray(new Predicate[0]));
		var groupPath = group.getPath(root.get(PROP_FINISH_TIME_GROUPS));
		criteriaQuery.groupBy(groupPath);

		criteriaQuery.select(builder.array(groupPath, builder.count(root)));
		
		Map<Integer, Integer> stats = new HashMap<>();
		for (var result: getSession().createQuery(criteriaQuery).getResultList()) 
			stats.put((int)result[0], ((Long)result[1]).intValue());
		return stats;
	}
	
	@Transactional
	@Override
	public void create(Build build) {
		Preconditions.checkArgument(build.isNew());
		build.setNumberScope(build.getProject().getForkRoot());
		build.setNumber(getNumberGenerator().getNextSequence(build.getNumberScope()));
		
		dao.persist(build);
		
		for (BuildParam param: build.getParams())
			buildParamService.create(param);
		for (BuildDependence dependence: build.getDependencies())
			dao.persist(dependence);
	}

	private Collection<Predicate> getPredicates(Subject subject, @Nullable Project project, From<Build, Build> root, CriteriaBuilder builder) {
		Collection<Predicate> predicates = new ArrayList<>();

		if (project != null) {
			predicates.add(builder.equal(root.get(Build.PROP_PROJECT), project));
		} else if (!SecurityUtils.isAdministrator(subject)) {
			Collection<Project> projects = SecurityUtils.getAuthorizedProjects(subject, new AccessProject());
			if (!projects.isEmpty()) {
				Path<Long> projectIdPath = root.get(Build.PROP_PROJECT).get(Project.PROP_ID);
				predicates.add(Criteria.forManyValues(builder, projectIdPath,
						projects.stream().map(AbstractEntity::getId).collect(Collectors.toSet()),
						projectService.getIds()));
			} else {
				predicates.add(builder.disjunction());
			}
		}
		
		return predicates;
	}
	
	private Predicate[] getPredicates(Subject subject, @Nullable Project project, @Nullable Criteria<Build> criteria, 
			CriteriaQuery<?> query, From<Build, Build> root, CriteriaBuilder builder) {
		Collection<Predicate> predicates = getPredicates(subject, project, root, builder);
		if (criteria != null) {
			var projectScope = project!=null? new ProjectScope(project, false, false):null;
			predicates.add(criteria.getPredicate(projectScope, query, root, builder));
		}
		return predicates.toArray(new Predicate[0]);
	}
	
	private CriteriaQuery<Build> buildCriteriaQuery(Subject subject, @Nullable Project project, 
			Session session,  EntityQuery<Build> query) {
		CriteriaBuilder builder = session.getCriteriaBuilder();
		CriteriaQuery<Build> criteriaQuery = builder.createQuery(Build.class);
		Root<Build> root = criteriaQuery.from(Build.class);
		criteriaQuery.select(root);
		
		criteriaQuery.where(getPredicates(subject, project, query.getCriteria(), criteriaQuery, root, builder));

		applyOrders(root, criteriaQuery, builder, query);
		
		return criteriaQuery;
	}
	
	@Sessional
	@Override
	public List<Build> query(Subject subject, Project project, EntityQuery<Build> query, 
			boolean loadLabels, int firstResult, int maxResults) {
		CriteriaQuery<Build> criteriaQuery = buildCriteriaQuery(subject, project, getSession(), query);
		Query<Build> hibernateQuery = getSession().createQuery(criteriaQuery);
		hibernateQuery.setFirstResult(firstResult);
		hibernateQuery.setMaxResults(maxResults);
		var builds = hibernateQuery.getResultList();
		if (!builds.isEmpty() && loadLabels) 
			labelService.populateLabels(builds);
		return builds;		
	}

	@SuppressWarnings("rawtypes")
	private void applyOrders(From<Build, Build> root, CriteriaQuery<?> criteriaQuery, CriteriaBuilder builder, 
			EntityQuery<Build> query) {
		List<jakarta.persistence.criteria.Order> orders = new ArrayList<>();
		for (EntitySort sort: query.getSorts()) {
			if (sort.getDirection() == ASCENDING)
				orders.add(builder.asc(QueryUtils.getPath(root, SORT_FIELDS.get(sort.getField()).getProperty())));
			else
				orders.add(builder.desc(QueryUtils.getPath(root, SORT_FIELDS.get(sort.getField()).getProperty())));
		}

		boolean found = false;
		for (var order: orders) {
			if (order.getExpression() instanceof SqmPath
					&& ((SqmPath) order.getExpression()).getReferencedPathSource().getPathName().equals(Build.PROP_SUBMIT_DATE)) {
				found = true;
				break;
			}
		}
		if (!found)
			orders.add(builder.desc(root.get(Build.PROP_SUBMIT_DATE)));

		criteriaQuery.orderBy(orders);
	}
	
	@Sessional
	protected Collection<Long> queryIds(Project project, EntityQuery<Build> query, int maxResults) {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<Long> criteriaQuery = builder.createQuery(Long.class);
		Root<Build> root = criteriaQuery.from(Build.class);
		criteriaQuery.select(root.get(Build.PROP_ID));

		var subject = userService.getSystem().asSubject();
		criteriaQuery.where(getPredicates(subject, project, query.getCriteria(), criteriaQuery, root, builder));

		applyOrders(root, criteriaQuery, builder, query);

		Query<Long> hibernateQuery = getSession().createQuery(criteriaQuery);
		hibernateQuery.setFirstResult(0);
		hibernateQuery.setMaxResults(maxResults);
		
		return hibernateQuery.list();
	}
	
	@Sessional
	@Override
	public int count(Subject subject, Project project, Criteria<Build> criteria) {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<Long> criteriaQuery = builder.createQuery(Long.class);
		Root<Build> root = criteriaQuery.from(Build.class);

		criteriaQuery.where(getPredicates(subject, project, criteria, criteriaQuery, root, builder));

		criteriaQuery.select(builder.count(root));
		return getSession().createQuery(criteriaQuery).uniqueResult().intValue();
	}
	
	@Sessional
	@Override
	public Map<ObjectId, Map<String, Collection<StatusInfo>>> queryStatus(Project project, Collection<ObjectId> commitIds) {
		Map<ObjectId, Map<String, Collection<StatusInfo>>> commitStatuses = new HashMap<>();
		
		Collection<ObjectId> batch = new HashSet<>();
		for (ObjectId commitId: commitIds) {
			batch.add(commitId);
			if (batch.size() == STATUS_QUERY_BATCH) {
				fillStatus(project, batch, commitStatuses);
				batch.clear();
			}
		}
		if (!batch.isEmpty())
			fillStatus(project, batch, commitStatuses);
		for (ObjectId commitId: commitIds) {
			if (!commitStatuses.containsKey(commitId))
				commitStatuses.put(commitId, new HashMap<>());
		}
		return commitStatuses;
	}
	
	@SuppressWarnings("unchecked")
	private void fillStatus(Project project, Collection<ObjectId> commitIds, 
			Map<ObjectId, Map<String, Collection<StatusInfo>>> commitStatuses) {
		Query<?> query = getSession().createQuery("select commitHash, jobName, status, refName, request.id from Build "
				+ "where project=:project and commitHash in :commitHashes", Object[].class);
		query.setParameter("project", project);
		query.setParameter("commitHashes", commitIds.stream().map(AnyObjectId::name).collect(Collectors.toList()));
		for (Object[] row: (List<Object[]>)query.list()) {
			ObjectId commitId = ObjectId.fromString((String) row[0]);
			String jobName = (String) row[1];
			Status status = (Status) row[2];
			String refName = (String) row[3];
			Long requestId = (Long) row[4];

            Map<String, Collection<StatusInfo>> commitStatus = commitStatuses.computeIfAbsent(commitId, k -> new HashMap<>());
            Collection<StatusInfo> jobStatus = commitStatus.computeIfAbsent(jobName, k -> new HashSet<>());
            jobStatus.add(new StatusInfo(status, requestId, refName));
		}
	}
	
	@Sessional
	protected long getMaxId() {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<Long> query = builder.createQuery(Long.class);
		Root<Build> root = query.from(Build.class);
		query.select(builder.max(root.get(Build.PROP_ID)));
		Long maxId = getSession().createQuery(query).getSingleResult();
		return maxId!=null?maxId:0;
	}

	@Override
	public void execute() {
		batchWorkExecutionService.submit(new BatchWorker("build-manager-house-keeping") {

			@Override
			public void doWorks(List<Prioritized> works) {
				if (clusterService.isLeaderServer()) {
					long maxId = getMaxId();
					Collection<Long> idsToPreserve = new HashSet<>();
					
					sessionService.run(() -> {
						for (Project project: projectService.query()) {
                            logger.debug("Populating preserved build ids of project '{}'...", project.getPath());
							List<BuildPreservation> preservations = project.getHierarchyBuildPreservations();
							if (preservations.isEmpty()) {
								idsToPreserve.addAll(queryIds(project, new BuildQuery(), Integer.MAX_VALUE));
							} else {
								for (BuildPreservation preservation: preservations) {
									try {
										BuildQuery query = BuildQuery.parse(project, preservation.getCondition(), false, false);
										int count;
										if (preservation.getCount() != null)
											count = preservation.getCount();
										else
											count = Integer.MAX_VALUE;
										idsToPreserve.addAll(queryIds(project, query, count));
									} catch (Exception e) {
										String message = String.format("Error parsing build preserve condition(project: %s, condition: %s)", 
												project.getPath(), preservation.getCondition());
										logger.error(message, e);
										idsToPreserve.addAll(queryIds(project, new BuildQuery(), Integer.MAX_VALUE));
									}
								}
							}
						}
					});
		
					EntityCriteria<Build> criteria = newCriteria();
					AtomicInteger firstResult = new AtomicInteger(0);
					
					while (transactionService.call(() -> {
						List<Build> builds = query(criteria, firstResult.get(), CLEANUP_BATCH);
						if (!builds.isEmpty()) {
							logger.debug("Checking build preservation: {}->{}", 
									firstResult.get()+1, firstResult.get()+builds.size());
						}
						for (Build build: builds) {
							if (build.isFinished() && build.getId() <= maxId && !idsToPreserve.contains(build.getId())) {
                                logger.debug("Deleting {}...", build.getReference());
								delete(build);
							}
						}
						firstResult.set(firstResult.get() + CLEANUP_BATCH);
						return builds.size() == CLEANUP_BATCH;
					})) {}			
				}		
			}

		}, new Prioritized(HOUSE_KEEPING_PRIORITY));		
	}

	@Override
	public ScheduleBuilder<?> getScheduleBuilder() {
		return CronScheduleBuilder.dailyAtHourAndMinute(0, 0);
	}
	
	@SuppressWarnings("unchecked")
	@Listen
	public void on(SystemStarting event) {
		logger.info("Caching build info...");
		
		HazelcastInstance hazelcastInstance = clusterService.getHazelcastInstance();
        cache = hazelcastInstance.getMap("buildCache");
        jobNames = hazelcastInstance.getMap("jobNames");

		var buildCacheInited = clusterService.getAtomicLong("buildCacheInited");
		clusterService.initWithLead(buildCacheInited, () -> {
			Query<?> query = dao.getSession().createQuery("select id, project.id, number, commitHash, jobName from Build", Object[].class);
			for (Object[] fields : (List<Object[]>) query.list()) {
				Long buildId = (Long) fields[0];
				Long projectId = (Long) fields[1];
				Long buildNumber = (Long) fields[2];
				cache.put(buildId, new BuildFacade(buildId, projectId, buildNumber, (String) fields[3]));
				populateJobNames(projectId, (String) fields[4]);
			}
			return 1L;			
		});
		
		taskId = taskScheduler.schedule(this);
	}

	@Listen
	public void on(SystemStopping event) {
		if (taskId != null)
			taskScheduler.unschedule(taskId);
	}
	
	private CriteriaQuery<Object[]> buildStreamPreviousQuery(Build build, Status status, String...fields) {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<Object[]> query = builder.createQuery(Object[].class);
		Root<Build> root = query.from(Build.class);
		
		List<Predicate> predicates = new ArrayList<>();
		predicates.add(builder.equal(root.get("project"), build.getProject()));
		predicates.add(builder.equal(root.get("jobName"), build.getJobName()));
		if (status != null)
			predicates.add(builder.equal(root.get("status"), status));
		predicates.add(builder.lessThan(root.get("number"), build.getNumber()));
		query.where(predicates.toArray(new Predicate[0]));
		List<Selection<?>> selections = new ArrayList<>();
		for (String field: fields)
			selections.add(root.get(field));
		query.select(builder.array(selections.toArray(Selection<?>[]::new)));
		
		return query;
	}
	
	@Sessional
	@Override
	public Collection<Long> queryStreamPreviousNumbers(Build build, Status status, int limit) {
		Map<ObjectId, Long> buildNumbers = new HashMap<>();
		CriteriaQuery<Object[]> query = buildStreamPreviousQuery(build, status, "commitHash", "number", "refName");
		var result = getSession().createQuery(query).list();
		for (Object[] fields: result) {
			if (build.getRefName().equals(fields[2]))
				buildNumbers.put(ObjectId.fromString((String) fields[0]), (Long)fields[1]);
		}
		
		if (buildNumbers.isEmpty()) {
			for (Object[] fields: result) 
				buildNumbers.put(ObjectId.fromString((String) fields[0]), (Long)fields[1]);
		}
		
		if (!buildNumbers.isEmpty()) {
			return getGitService().filterParents(build.getProject(), build.getCommitId(), 
					buildNumbers, limit);
		} else { 
			return new HashSet<>();
		}
	}
	
	private GitService getGitService() {
		return OneDev.getInstance(GitService.class);
	}

	@Sessional
	@Override
	public Build findStreamPrevious(Build build, Status status) {
		Map<ObjectId, Long> buildIds = new HashMap<>();
		var result = getSession().createQuery(buildStreamPreviousQuery(
				build, status, "commitHash", "id", "refName")).list();
		for (Object[] fields: result) {
			if (build.getRefName().equals(fields[2]))
				buildIds.put(ObjectId.fromString((String) fields[0]), (Long)fields[1]);
		}
		if (buildIds.isEmpty()) {
			for (Object[] fields: result) 
				buildIds.put(ObjectId.fromString((String) fields[0]), (Long)fields[1]);
		}
		
		if (!buildIds.isEmpty()) {
			Collection<Long> filtered = getGitService().filterParents(
					build.getProject(), build.getCommitId(), buildIds, 1);
			if (!filtered.isEmpty())
				return load(filtered.iterator().next());
		}
		return null;
	}
	
	@Override
	public Collection<Long> getNumbers(Long projectId) {
		return cache.project(
				input -> input.getValue().getNumber(), 
				mapEntry -> mapEntry.getValue().getProjectId().equals(projectId));
	}

	@Override
	public Collection<Long> filterNumbers(Long projectId, Collection<String> commitHashes) {
		return cache.project(
				input -> input.getValue().getNumber(),
				mapEntry -> {
					var build = mapEntry.getValue();
					return build.getProjectId().equals(projectId) 
							&& commitHashes.contains(build.getCommitHash());					
				});
	}
	
	private void populateJobNames(Long projectId, String jobName) {		
		jobNames.compute(projectId, (key, existingJobNames) -> {
			Collection<String> jobNamesOfProject = existingJobNames != null ? existingJobNames : new HashSet<>();
			jobNamesOfProject.add(jobName);
			return jobNamesOfProject;
		});
	}

	@Override
	public Collection<String> getJobNames(@Nullable Project project) {
		Collection<String> jobNames = new HashSet<>();
		for (Map.Entry<Long, Collection<String>> entry: this.jobNames.entrySet()) { 
			if (project == null || project.getId().equals(entry.getKey()))
				jobNames.addAll(entry.getValue());
		}
		return jobNames;
	}
	
	@Transactional
	@Override
	public void delete(Collection<Build> builds) {
		for (Build build: builds)
			delete(build);
	}

	@Sessional
	@Override
	public Collection<Build> query(Agent agent, Status status) {
		EntityCriteria<Build> criteria = EntityCriteria.of(Build.class);
		EntityCriteria<Build> agentCriteria = criteria.createCriteria(Build.PROP_AGENT, jakarta.persistence.criteria.JoinType.INNER);
		if (status != null) 
			agentCriteria.add(Restrictions.eq(Build.PROP_STATUS, status));
		return query(criteria);
	}

	@Sessional
	@Override
	public List<ProjectBuildStatusStat> queryStatusStats(Collection<Project> projects) {
		if (projects.isEmpty()) {
			return new ArrayList<>();
		} else {
			CriteriaBuilder builder = getSession().getCriteriaBuilder();
			CriteriaQuery<ProjectBuildStatusStat> criteriaQuery = builder.createQuery(ProjectBuildStatusStat.class);
			Root<Build> root = criteriaQuery.from(Build.class);
			criteriaQuery.select(builder.construct(ProjectBuildStatusStat.class,
					root.get(Build.PROP_PROJECT).get(Project.PROP_ID), 
					root.get(Build.PROP_STATUS), 
					builder.count(root)));
			criteriaQuery.groupBy(root.get(Build.PROP_PROJECT), root.get(Build.PROP_STATUS));
			
			criteriaQuery.where(root.get(Build.PROP_PROJECT).in(projects));
			criteriaQuery.orderBy(builder.asc(root.get(Build.PROP_STATUS)));
			
			return getSession().createQuery(criteriaQuery).getResultList();
		}
	}

	@Override
	public Build find(String uuid) {
		EntityCriteria<Build> criteria = newCriteria();
		criteria.add(Restrictions.eq(Issue.PROP_UUID, uuid));
		criteria.setCacheable(true);
		return find(criteria);
	}
	
	@Override
	@Nullable
	public ArtifactInfo getArtifactInfo(Build build, @Nullable String artifactPath) {
		Long projectId = build.getProject().getId();
		Long buildNumber = build.getNumber();
		return projectService.runOnActiveServer(projectId, () -> {
			File artifactsDir = getArtifactsDir(projectId, buildNumber);
			File artifactFile;
			if (artifactPath != null)
				artifactFile = new File(artifactsDir, artifactPath);
			else
				artifactFile = artifactsDir;

			if (artifactFile.exists()) {
				if (artifactFile.isFile()) {
					String mediaType = Files.probeContentType(artifactFile.toPath());
					if (mediaType == null)
						mediaType = MediaType.APPLICATION_OCTET_STREAM;
					return new FileInfo(artifactPath, artifactFile.lastModified(),
							artifactFile.length(), mediaType);
				} else {
					List<ArtifactInfo> children = new ArrayList<>();
					int baseLen = artifactsDir.getAbsolutePath().length() + 1;
					for (File child : artifactFile.listFiles()) {
						if (!isVersionFile(child) && !child.getName().equals(SHARE_TEST_DIR)) {
							var relativePath = child.getAbsolutePath().substring(baseLen);
							if (child.isFile()) {
								children.add(new FileInfo(relativePath, child.lastModified(),
										child.length(), null));
							} else {
								children.add(new DirectoryInfo(relativePath, child.lastModified(), null));
							}
						}
					}
					children.sort((o1, o2) -> {
                        if (o1 instanceof FileInfo && o2 instanceof FileInfo
                                || (o1 instanceof DirectoryInfo) && (o2 instanceof DirectoryInfo)) {
                            return o1.getPath().compareTo(o2.getPath());
                        } else if (o1 instanceof FileInfo) {
                            return 1;
                        } else {
                            return -1;
                        }
                    });
					return new DirectoryInfo(artifactPath, artifactFile.lastModified(), children);
				}
			} else {
				return null;
			}
		});
	}

	@Override
	public void downloadArtifact(Long projectId, Long buildNumber, String artifactPath, OutputStream os) {
		var activeServer = projectService.getActiveServer(projectId, true);
		if (activeServer.equals(clusterService.getLocalServerAddress())) {
			read(getArtifactsLockName(projectId, buildNumber), () -> {
				File artifactFile = new File(getArtifactsDir(projectId, buildNumber), artifactPath);
				try (var is = new FileInputStream(artifactFile)) {
					IOUtils.copy(is, os, BUFFER_SIZE);
				}
				return null;
			});
		} else {
            try (Client client = ClientBuilder.newClient()) {
                String serverUrl = clusterService.getServerUrl(activeServer);
                WebTarget target = client.target(serverUrl).path("~api/cluster/artifact")
                        .queryParam("projectId", projectId)
                        .queryParam("buildNumber", buildNumber)
                        .queryParam("artifactPath", artifactPath);
                Invocation.Builder builder = target.request();
                builder.header(AUTHORIZATION, BEARER + " "
                        + clusterService.getCredential());
                try (Response response = builder.get()) {
                    checkStatus(response);
                    try (var is = response.readEntity(InputStream.class)) {
                        IOUtils.copy(is, os, BUFFER_SIZE);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                }
            }
		}
	}

	@Override
	public void uploadArtifact(Long projectId, Long buildNumber, String artifactPath, InputStream is) {
		var activeServer = projectService.getActiveServer(projectId, true);
		if (activeServer.equals(clusterService.getLocalServerAddress())) {
			write(getArtifactsLockName(projectId, buildNumber), () -> {
				var artifactsDir = storageService.initArtifactsDir(projectId, buildNumber);
				File artifactFile = new File(artifactsDir, artifactPath);
				FileUtils.createDir(artifactFile.getParentFile());
				try (var os = new BufferedOutputStream(new FileOutputStream(artifactFile), BUFFER_SIZE)) {
					IOUtils.copy(is, os, BUFFER_SIZE);
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
				projectService.directoryModified(projectId, artifactsDir);
				return null;
			});
		} else {
			Client client = ClientBuilder.newClient();
            try (client) {
                client.property(ClientProperties.REQUEST_ENTITY_PROCESSING, "CHUNKED");
                String serverUrl = clusterService.getServerUrl(activeServer);
                WebTarget target = client.target(serverUrl)
                        .path("~api/cluster/artifact")
                        .queryParam("projectId", projectId)
                        .queryParam("buildNumber", buildNumber)
                        .queryParam("artifactPath", artifactPath);
                Invocation.Builder builder = target.request();
                builder.header(AUTHORIZATION, BEARER + " " + clusterService.getCredential());
                StreamingOutput output = os -> {
                    try {
                        IOUtils.copy(is, os, BUFFER_SIZE);
                    } finally {
                        os.close();
                    }
                };
                try (Response response = builder.post(Entity.entity(output, MediaType.APPLICATION_OCTET_STREAM))) {
                    checkStatus(response);
                }
            }
		}
	}
	
	@Override
	public void deleteArtifact(Build build, @Nullable String artifactPath) {
		Long projectId = build.getProject().getId();
		Long buildNumber = build.getNumber();
		projectService.runOnActiveServer(projectId, () -> write(getArtifactsLockName(projectId, buildNumber), () -> {
			File artifactsDir = getArtifactsDir(projectId, buildNumber);
			if (artifactPath != null) {
				File artifactFile = new File(artifactsDir, artifactPath);
				if (artifactFile.exists()) {
					if (artifactFile.isFile())
						FileUtils.deletePath(artifactFile);
					else 
						FileUtils.deletePath(artifactsDir);
				} else {
					String errorMessage = String.format(
							"Unable to find specified artifact (project: %s, build number: %d, artifact path: %s)",
							projectId, buildNumber, artifactPath);
					throw new ExplicitException(errorMessage);
				}
			} else {
				FileUtils.cleanDir(artifactsDir);
			}
			projectService.directoryModified(projectId, artifactsDir);
			return null;
		}));
	}

	@Override
	public void syncBuilds(Long projectId, String activeServer) {
		projectService.syncDirectory(projectId, BUILDS_DIR, (suffix) -> projectService.syncDirectory(projectId, BUILDS_DIR + "/" + suffix, (buildNumberString) -> {
            var buildNumber = valueOf(buildNumberString);
            var buildPath = getProjectRelativeDirPath(buildNumber);
            projectService.syncDirectory(projectId, buildPath + "/" + LOG_DIR,
                    getLogLockName(projectId, buildNumber), activeServer);
            if (clusterService.runOnServer(activeServer, () -> getArtifactsDir(projectId, buildNumber).exists())) {
                var artifactsDir = storageService.initArtifactsDir(projectId, buildNumber);
                var artifactsPath = Build.getProjectRelativeDirPath(buildNumber) + "/" + ARTIFACTS_DIR;
                if (!projectService.isSharedDir(artifactsDir, activeServer, projectId, artifactsPath)) {
                    projectService.syncDirectory(projectId, buildPath + "/" + ARTIFACTS_DIR,
                            getArtifactsLockName(projectId, buildNumber), activeServer);
                }
            }
            storageSyncers.forEach(it->it.sync(projectId, buildNumber, activeServer));
        }, activeServer), activeServer);
	}

	@Override
	public File getBuildDir(Long projectId, Long buildNumber) {
		return projectService.getSubDir(projectId, Build.getProjectRelativeDirPath(buildNumber));
	}

	@Override
	public File getArtifactsDir(Long projectId, Long buildNumber) {
		return new File(getBuildDir(projectId, buildNumber), ARTIFACTS_DIR);
	}

}
