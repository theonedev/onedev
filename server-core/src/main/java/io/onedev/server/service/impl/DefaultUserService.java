package io.onedev.server.service.impl;

import com.google.common.base.Preconditions;
import com.hazelcast.core.HazelcastInstance;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import io.onedev.commons.bootstrap.Bootstrap;
import io.onedev.commons.loader.ManagedSerializedForm;
import io.onedev.commons.utils.ExceptionUtils;
import io.onedev.commons.utils.ExplicitException;
import io.onedev.commons.utils.FileUtils;
import io.onedev.commons.utils.StringUtils;
import io.onedev.server.ai.AiTask;
import io.onedev.server.ai.TaskTool;
import io.onedev.server.ai.ToolUtils;
import io.onedev.server.cluster.ClusterService;
import io.onedev.server.cluster.ClusterTask;
import io.onedev.server.event.Listen;
import io.onedev.server.event.cluster.NodeStarted;
import io.onedev.server.event.entity.EntityPersisted;
import io.onedev.server.event.entity.EntityRemoved;
import io.onedev.server.event.system.SystemStarted;
import io.onedev.server.event.system.SystemStarting;
import io.onedev.server.model.*;
import io.onedev.server.model.support.TwoFactorAuthentication;
import io.onedev.server.model.support.code.BranchProtection;
import io.onedev.server.model.support.code.TagProtection;
import io.onedev.server.persistence.IdService;
import io.onedev.server.persistence.SessionService;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.persistence.annotation.Transactional;
import io.onedev.server.persistence.dao.EntityCriteria;
import io.onedev.server.persistence.dao.Restrictions;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.*;
import io.onedev.server.util.PathIndexUtils;
import io.onedev.server.util.SiteSyncUtils;
import io.onedev.server.util.concurrent.BatchWorkExecutionService;
import io.onedev.server.util.concurrent.BatchWorker;
import io.onedev.server.util.concurrent.Prioritized;
import io.onedev.server.util.facade.UserCache;
import io.onedev.server.util.facade.UserFacade;
import io.onedev.server.util.usage.Usage;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.persistence.LockModeType;
import jakarta.persistence.criteria.*;
import org.apache.commons.lang3.RandomStringUtils;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.query.Query;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static io.onedev.commons.utils.LockUtils.read;
import static io.onedev.commons.utils.LockUtils.write;
import static io.onedev.server.ai.ToolUtils.getToolArguments;
import static io.onedev.server.model.User.Type.SERVICE;
import static io.onedev.server.util.SiteSyncUtils.syncDirectory;

@Singleton
public class DefaultUserService extends BaseEntityService<User> implements UserService, Serializable {
	
	private static final Logger logger = LoggerFactory.getLogger(DefaultUserService.class);
	
	private static final int TIMEOUT_SECONDS = 600;

	private static final int EMPTY_RESPONSE_MAX_RETRIES = 3;

	private static final String EMPTY_RESPONSE_PROMPT =
			"Your previous turn was empty. Please reply with your answer.";

	private static final int SYNC_PRIORITY = 50;

	@Inject
	private BatchWorkExecutionService batchWorkExecutionService;

	@Inject
    private ProjectService projectService;
    
    @Inject
    private SettingService settingService;
    
    @Inject
    private IssueFieldService issueFieldService;
    
    @Inject
    private IdService idService;
    
    @Inject
    private EmailAddressService emailAddressService;
            
    @Inject
    private TransactionService transactionService;
    
    @Inject
    private ClusterService clusterService;

	@Inject
	private ExecutorService executorService;

	@Inject
	private SessionService sessionService;

	@Inject
	private ManagedFutureService managedFutureService;

	@Inject
	private CodeCommentService codeCommentService;

	@Inject
	private CodeCommentReplyService codeCommentReplyService;
	
	private volatile UserCache cache;

	private static final BatchWorker SYNC_WORKER = new BatchWorker("data-sync") {

		@Serial
		private static final long serialVersionUID = 1L;

		@Override
		public void doWorks(List<Prioritized> works) {
			var syncWithServer = ((SyncWork) works.get(works.size() - 1)).syncWithServer;
			try {
				syncDirectory(syncWithServer, "users", userId -> {
					syncDirectory(syncWithServer, "users/" + userId, dataType -> {
						if (dataType.equals("workspace-data")) {
							syncDirectory(syncWithServer, "users/" + userId + "/workspace-data", encodedDataKey -> {
								var dataKey = User.decodeWorkspaceDataKey(encodedDataKey);
								var lockName = User.getWorkspaceDataLockName(Long.valueOf(userId), dataKey);
								syncDirectory(syncWithServer, "users/" + userId + "/workspace-data/" + encodedDataKey,
									false, lockName, lockName);
							}, true);
						}
					}, true);
				}, true);
			} catch (Exception e) {
				logger.error(String.format("Error syncing data from server '%s'", syncWithServer), e);
			}
		}
	};

	@Transactional
	@Override
	public void replicate(User user) {
		getSession().merge(user);
		idService.useId(getSession(), User.class, user.getId());
		var facade = user.getFacade();
		if (facade.getId() > 0)
			transactionService.runAfterCommit(() -> cache.put(facade.getId(), facade));
	}
	
    @Transactional
    @Override
	public void update(User user, String oldName) {
		Preconditions.checkState(!user.isNew());
		
    	user.setName(user.getName().toLowerCase());
    	
    	dao.persist(user);

    	if (oldName != null && !oldName.equals(user.getName())) {
			for (Project project: projectService.query()) {
				try {
					for (BranchProtection protection : project.getBranchProtections())
						protection.onRenameUser(oldName, user.getName());
					for (TagProtection protection : project.getTagProtections())
						protection.onRenameUser(oldName, user.getName());
					project.getIssueSetting().onRenameUser(oldName, user.getName());
					project.getPullRequestSetting().onRenameUser(oldName, user.getName());
					for (var spec : project.getWorkspaceSpecs())
						spec.onRenameUser(oldName, user.getName());
				} catch (Exception e) {
					throw new RuntimeException("Error checking user reference in project '" + project.getPath() + "'", e);
				}
    		}
    		settingService.onRenameUser(oldName, user.getName());
    		issueFieldService.onRenameUser(oldName, user.getName());
    	}
    }
    
	@Transactional
	@Override
	public boolean enrollTwoFactorAuthentication(User user, TwoFactorAuthentication factor) {
		getSession().refresh(user, LockModeType.PESSIMISTIC_WRITE);
		if (user.getTwoFactorAuthentication() != null)
			return false;
		user.setTwoFactorAuthentication(factor);
		update(user, null);
		return true;
	}

	@Transactional
	@Override
	public boolean consumeRecoveryCode(User user, String code) {
		getSession().refresh(user, LockModeType.PESSIMISTIC_WRITE);
		var factor = user.getTwoFactorAuthentication();
		if (factor == null || !factor.getScratchCodes().remove(code))
			return false;
		update(user, null);
		return true;
	}

	@Transactional
    @Override
    public void create(User user) {
		Preconditions.checkState(user.isNew());
		user.setName(user.getName().toLowerCase());
		dao.persist(user);
    }
    
    @Sessional
    @Override
    public User getRoot() {
    	return load(User.ROOT_ID);
    }

    @Sessional
    @Override
    public User getSystem() {
    	return load(User.SYSTEM_ID);
    }
    
    @Sessional
    @Override
    public User getUnknown() {
    	return load(User.UNKNOWN_ID);
    }
    
    @Transactional
    @Override
	public void delete(User user) {
		checkUsage(user);
		doDelete(user);
	}

	@Transactional
	@Override
	public void delete(Collection<User> users) {
		users.forEach(this::checkUsage);
		users.forEach(this::doDelete);
	}

	private void doDelete(User user) {
		var session = getSession();
		session.createQuery("from CodeComment where user=:user and draft=true", CodeComment.class)
				.setParameter("user", user).getResultList().forEach(codeCommentService::delete);

		var unknown = getUnknown();
		for (var field : List.of("user", "lastActivity.user", "statusChangedBy")) {
			session.createMutationQuery("update CodeComment set %1$s=:unknown where %1$s=:user".formatted(field))
					.setParameter("user", user).setParameter("unknown", unknown).executeUpdate();
		}
		session.createMutationQuery("update CodeCommentReply set user=:unknown where user=:user and draft=false")
				.setParameter("user", user).setParameter("unknown", unknown).executeUpdate();

		session.createQuery("from CodeCommentReply where user=:user and draft=true", CodeCommentReply.class)
				.setParameter("user", user).getResultList().forEach(codeCommentReplyService::delete);

		var query = session.createMutationQuery("update PullRequest set submitter=:unknown where submitter=:submitter");
    	query.setParameter("submitter", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();

		session.createMutationQuery("""
				update PullRequest set autoMerge.enabled=false, autoMerge.user=null, autoMerge.mergePlan=null
				where autoMerge.user=:user
				""").setParameter("user", user).executeUpdate();

		query = session.createMutationQuery("update Pack set user=:unknown where user=:user");
		query.setParameter("user", user);
		query.setParameter("unknown", unknown);
		query.executeUpdate();

		query = session.createMutationQuery("update Audit set user=:unknown where user=:user");
		query.setParameter("user", user);
		query.setParameter("unknown", unknown);
		query.executeUpdate();
		
		query = session.createMutationQuery("update Build set submitter=:unknown where submitter=:submitter");
    	query.setParameter("submitter", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();
    	
		query = session.createMutationQuery("update Build set canceller=:unknown where canceller=:canceller");
    	query.setParameter("canceller", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();
    	
		query = session.createMutationQuery("update PullRequest set lastActivity.user=:unknown where lastActivity.user=:user");
    	query.setParameter("user", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();

		query = session.createMutationQuery("update PullRequestReaction set user=:unknown where user=:user");
    	query.setParameter("user", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();
		
		query = session.createMutationQuery("update PullRequestChange set user=:unknown where user=:user");
    	query.setParameter("user", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();
    	
		query = session.createMutationQuery("update PullRequestComment set user=:unknown where user=:user");
    	query.setParameter("user", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();

		query = session.createMutationQuery("update PullRequestCommentReaction set user=:unknown where user=:user");
    	query.setParameter("user", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();
		
		query = session.createMutationQuery("update Issue set submitter=:unknown where submitter=:submitter");
    	query.setParameter("submitter", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();
    	
		query = session.createMutationQuery("update Issue set lastActivity.user=:unknown where lastActivity.user=:user");
    	query.setParameter("user", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();

		query = session.createMutationQuery("update IssueReaction set user=:unknown where user=:user");
    	query.setParameter("user", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();
		
		query = session.createMutationQuery("update IssueComment set user=:unknown where user=:user");
    	query.setParameter("user", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();
    	
		query = session.createMutationQuery("update IssueCommentReaction set user=:unknown where user=:user");
    	query.setParameter("user", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();

		query = session.createMutationQuery("update IssueWorkReaction set user=:unknown where user=:user");
    	query.setParameter("user", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();

		query = session.createMutationQuery("update IssueChange set user=:unknown where user=:user");
    	query.setParameter("user", user);
		query.setParameter("unknown", unknown);
    	query.executeUpdate();
		
		dao.remove(user);

		var userId = user.getId();
		clusterService.runOnAllServers(() -> {
			FileUtils.deletePath(getUserDir(userId));
			return null;
		});
    }

	private void checkUsage(User user) {
    	Usage usage = new Usage();
		for (Project project: projectService.query()) {
			try {
				Usage usageInProject = new Usage();
				for (BranchProtection protection : project.getBranchProtections())
					usageInProject.add(protection.onDeleteUser(user.getName()));
				for (TagProtection protection : project.getTagProtections())
					usageInProject.add(protection.onDeleteUser(user.getName()));
				usageInProject.add(project.getIssueSetting().onDeleteUser(user.getName()));
				usageInProject.add(project.getPullRequestSetting().onDeleteUser(user.getName()));
				for (var spec : project.getWorkspaceSpecs())
					spec.onDeleteUser(user.getName());
				usageInProject.prefix("project '" + project.getPath() + "': settings");
				usage.add(usageInProject);
			} catch (Exception e) {
				throw new RuntimeException("Error checking user reference in project '" + project.getPath() + "'", e);
			}
		}

		usage.add(settingService.onDeleteUser(user.getName()));
		
		usage.checkInUse("User '" + user.getName() + "'");    	
	}

	@Transactional
	@Override
	public void disable(User user) {
		checkUsage(user);
		
		for (var authorization: user.getProjectAuthorizations())
			dao.remove(authorization);
		for (var membership: user.getMemberships())
			dao.remove(membership);
		for (var authorization: user.getIssueAuthorizations())
			dao.remove(authorization);
		for (var dashboard: user.getDashboards())
			dao.remove(dashboard);
		for (var token: user.getAccessTokens())
			dao.remove(token);
		for (var visit: user.getDashboardVisits())
			dao.remove(visit);
		for (var share: user.getDashboardShares())
			dao.remove(share);	
		for (var review: user.getPullRequestReviews())
			dao.remove(review);
		for (var assignment: user.getPullRequestAssignments())
			dao.remove(assignment);
		for (var watch: user.getPullRequestWatches())
			dao.remove(watch);
		for (var watch: user.getIssueWatches())
			dao.remove(watch);
		for (var vote: user.getIssueVotes())
			dao.remove(vote);
		for (var stopwatch: user.getStopwatches())
			dao.remove(stopwatch);
		for (var ssoAccount: user.getSsoAccounts())
			dao.remove(ssoAccount);

		for (var personalization: user.getIssueQueryPersonalizations())
			dao.remove(personalization);
		for (var personalization: user.getBuildQueryPersonalizations())
			dao.remove(personalization);
		for (var personalization: user.getPackQueryPersonalizations())
			dao.remove(personalization);
		for (var personalization: user.getPullRequestQueryPersonalizations())
			dao.remove(personalization);
		for (var personalization: user.getCommitQueryPersonalizations())
			dao.remove(personalization);
		for (var personalization: user.getCodeCommentQueryPersonalizations())
			dao.remove(personalization);

		for (var sshKey: user.getSshKeys())
			dao.remove(sshKey);
		for (var gpgKey: user.getGpgKeys())
			dao.remove(gpgKey);
		for (var pendingSuggestionApply: user.getPendingSuggestionApplies())
			dao.remove(pendingSuggestionApply);
		for (var mention: user.getCodeCommentMentions())
			dao.remove(mention);
		for (var mention: user.getIssueMentions())
			dao.remove(mention);
		for (var mention: user.getPullRequestMentions())
			dao.remove(mention);

		user.setPassword(null);
		user.setDisabled(true);

		dao.persist(user);
	}

	@Transactional
	@Override
	public void convertToServiceAccount(User user) {
		for (var emailAddress: user.getEmailAddresses())
			dao.remove(emailAddress);
		for (var visit: user.getDashboardVisits())
			dao.remove(visit);
		for (var share: user.getDashboardShares())
			dao.remove(share);	
		for (var review: user.getPullRequestReviews())
			dao.remove(review);
		for (var assignment: user.getPullRequestAssignments())
			dao.remove(assignment);
		for (var watch: user.getPullRequestWatches())
			dao.remove(watch);
		for (var watch: user.getIssueWatches())
			dao.remove(watch);
		for (var vote: user.getIssueVotes())
			dao.remove(vote);
		for (var stopwatch: user.getStopwatches())
			dao.remove(stopwatch);
		for (var ssoAccount: user.getSsoAccounts())
			dao.remove(ssoAccount);

		for (var personalization: user.getIssueQueryPersonalizations())
			dao.remove(personalization);
		for (var personalization: user.getBuildQueryPersonalizations())
			dao.remove(personalization);
		for (var personalization: user.getPackQueryPersonalizations())
			dao.remove(personalization);
		for (var personalization: user.getPullRequestQueryPersonalizations())
			dao.remove(personalization);
		for (var personalization: user.getCommitQueryPersonalizations())
			dao.remove(personalization);
		for (var personalization: user.getCodeCommentQueryPersonalizations())
			dao.remove(personalization);

		for (var pendingSuggestionApply: user.getPendingSuggestionApplies())
			dao.remove(pendingSuggestionApply);
		for (var mention: user.getCodeCommentMentions())
			dao.remove(mention);
		for (var mention: user.getIssueMentions())
			dao.remove(mention);
		for (var mention: user.getPullRequestMentions())
			dao.remove(mention);

		user.setPassword(null);
		user.setType(SERVICE);

		dao.persist(user);		
	}

	@Transactional
	@Override
	public void convertToServiceAccounts(Collection<User> users) {
		for (var user: users) 
			convertToServiceAccount(user);
	}
	
	@Transactional
	@Override
	public void disable(Collection<User> users) {
		for (var user: users) 
			disable(user);
	}

	@Transactional
	@Override
	public void enable(User user) {
		user.setDisabled(false);
		dao.persist(user);
	}

	@Transactional
	@Override
	public void enable(Collection<User> users) {
		for (var user: users)
			enable(user);
	}
	
	@Sessional
    @Override
    public User findByName(String userName) {
		UserFacade facade = cache.findByName(userName);
		if (facade != null)
			return load(facade.getId());
		else
			return null;
    }

    @Override
    public UserFacade findFacadeByName(String userName) {
		return cache.findByName(userName);
    }

    @Override
    public UserFacade findFacadeById(Long userId) {
		return cache.get(userId);
    }
	
	@Sessional
    @Override
    public User findByFullName(String fullName) {
		UserFacade facade = cache.findByFullName(fullName);
		if (facade != null)
			return load(facade.getId());
		else
			return null;
    }

	@Override
	public void lockForUpdate(User user) {
		var session = getSession();
		var dialect = session.getSessionFactory().unwrap(SessionFactoryImplementor.class).getJdbcServices().getDialect();
		// HSQLDB MVCC only serializes writes, including an update that preserves the value.
		if (dialect instanceof HSQLDialect) {
			session.createMutationQuery("update User set passwordResetCode = passwordResetCode where id = :id")
					.setParameter("id", user.getId()).executeUpdate();
		}
		session.refresh(user, LockModeType.PESSIMISTIC_WRITE);
	}

	@Transactional
	@Override
	public PasswordReset issuePasswordReset(User user, @Nullable String loginNameOrEmail) {
		lockForUpdate(user);
		if (loginNameOrEmail == null) {
			if (user.isDisabled())
				throw new ExplicitException("Cannot set up a password for a disabled account");
			if (user.getType() != User.Type.ORDINARY)
				throw new ExplicitException("Only ordinary accounts can have a password");
			if (user.getPassword() != null)
				throw new ExplicitException("This account already has a local password");
		} else if (user.isDisabled() || user.getType() != User.Type.ORDINARY || user.getPassword() == null) {
			return null;
		}

		// Resolve the recipient under the same lock used to revoke links on email changes.
		boolean byEmail = loginNameOrEmail != null && loginNameOrEmail.contains("@");
		var query = getSession().createQuery("""
				select e.value from EmailAddress e
				where e.owner = :user and e.verificationCode is null and
				""" + (byEmail ? "e.value = :email" : "e.primary = true"), String.class);
		query.setParameter("user", user);
		if (byEmail)
			query.setParameter("email", loginNameOrEmail.toLowerCase());
		var recipient = query.uniqueResult();
		if (recipient == null)
			return null;

		var code = RandomStringUtils.secure().nextAlphanumeric(40);
		user.setPasswordResetCode(code);
		update(user, null);
		return new PasswordReset(recipient, code);
	}

	@Sessional
	@Override
	public User findByPasswordResetCode(String passwordResetCode) {
		var user = find(newCriteria().add(Restrictions.eq("passwordResetCode", passwordResetCode)));
		return user != null && user.isPasswordResetCodeValid(passwordResetCode) ? user : null;
	}

	@Transactional
	@Override
	public boolean resetPassword(String code, String encryptedPassword) {
		var user = findByPasswordResetCode(code);
		if (user == null)
			return false;
		lockForUpdate(user);
		if (!user.isPasswordResetCodeValid(code))
			return false;
		user.setPassword(encryptedPassword);
		update(user, null);
		return true;
	}
	
	@Override
	public List<User> query() {
		EntityCriteria<User> criteria = newCriteria();
		criteria.add(Restrictions.gt("id", 0L));
		criteria.setCacheable(true);
		return query(criteria);
	}
	
	@Override
	public int count() {
		return cache.size();
	}

	private Predicate[] getPredicates(CriteriaBuilder builder, CriteriaQuery<?> query, 
			Root<User> root, String term) {
		if (term != null) {
			term = "%" + term.toLowerCase() + "%";
			
			Subquery<EmailAddress> addressQuery = query.subquery(EmailAddress.class);
			Root<EmailAddress> addressRoot = addressQuery.from(EmailAddress.class);
			addressQuery.select(addressRoot);
			
			Predicate ownerPredicate = builder.equal(addressRoot.get(EmailAddress.PROP_OWNER), root);
			Predicate valuePredicate = builder.like(addressRoot.get(EmailAddress.PROP_VALUE), term);
			return new Predicate[] {
					builder.gt(root.get(AbstractEntity.PROP_ID), 0),
					builder.or(
							builder.like(root.get(User.PROP_NAME), term), 
							builder.like(builder.lower(root.get(User.PROP_FULL_NAME)), term), 
							builder.exists(addressQuery.where(ownerPredicate, valuePredicate)))};
		} else {
			return new Predicate[] {builder.gt(root.get(AbstractEntity.PROP_ID), 0)};
		}
	}
	
	@Override
	public List<User> query(String term, int firstResult, int maxResults) {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<User> criteriaQuery = builder.createQuery(User.class);
		Root<User> root = criteriaQuery.from(User.class);
		
		criteriaQuery.where(getPredicates(builder, criteriaQuery, root, term));
		criteriaQuery.orderBy(builder.asc(root.get(User.PROP_NAME)));
		
		Query<User> query = getSession().createQuery(criteriaQuery);
		query.setFirstResult(firstResult);
		query.setMaxResults(maxResults);
		
		return query.getResultList();
	}

	@Sessional
	@Override
	public int count(String term) {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<Long> criteriaQuery = builder.createQuery(Long.class);
		Root<User> root = criteriaQuery.from(User.class);
		
		criteriaQuery.select(builder.count(root));
		criteriaQuery.where(getPredicates(builder, criteriaQuery, root, term));

		return getSession().createQuery(criteriaQuery).uniqueResult().intValue();
	}

	@Sessional
	@Override
	public User findByVerifiedEmailAddress(String emailAddressValue) {
		EmailAddress emailAddress = emailAddressService.findByValue(emailAddressValue);
		if (emailAddress != null && emailAddress.isVerified()) 
			return emailAddress.getOwner();
		else
			return null;
	}

	@Sessional
	@Override
	public void execute(User ai, AiTask task) {
		Preconditions.checkState(ai.getType() == User.Type.AI);
		var taskId = UUID.randomUUID().toString();
		var subject = ai.asSubject();
		var aiSetting = ai.getAiSetting();
		transactionService.runAfterCommit(() -> {
			var future = executorService.submit(() -> {
				try {
					var chatModel = aiSetting.getModelSetting().getChatModel();
					var messages = new ArrayList<ChatMessage>();
					messages.add(new SystemMessage("Your name is %s".formatted(ai.getName())));
					if (aiSetting.getSystemPrompt() != null)
						messages.add(new SystemMessage(aiSetting.getSystemPrompt()));
					if (task.getSystemPrompt() != null)
						messages.add(new SystemMessage(task.getSystemPrompt()));
					messages.add(new UserMessage(task.getUserPrompt()));
					var tools = task.getTools();
					var toolSpecifications = tools.stream()
							.map(TaskTool::getSpecification)
							.collect(Collectors.toList());

					ToolUtils.filterDuplications(toolSpecifications);

					var calledTools = new HashSet<String>();
					var taskChecker = task.getTaskChecker();
					var emptyResponseRetryCount = new AtomicInteger(0);
					while (true) {
						if (Thread.interrupted())
							throw new InterruptedException();								
						var chatRequest = ChatRequest.builder()
							.messages(messages)
							.toolSpecifications(toolSpecifications)
							.build();
						var response = chatModel.chat(chatRequest);
						var aiMessage = response.aiMessage();
						
						if (!aiMessage.hasToolExecutionRequests()) {
							if (taskChecker.isResponseRequired(calledTools)) {
								var responseText = aiMessage.text();
								if (StringUtils.isNotBlank(responseText)) {
									sessionService.run(() -> {
										task.getResponseHandler().onResponse(
											Preconditions.checkNotNull(SecurityUtils.getUser(subject)),
											responseText);
									});
									break;
								} else if (emptyResponseRetryCount.incrementAndGet() <= EMPTY_RESPONSE_MAX_RETRIES) {
									messages.add(new UserMessage(EMPTY_RESPONSE_PROMPT));
									continue;
								} else {
									sessionService.run(() -> {
										task.getResponseHandler().onResponse(
											Preconditions.checkNotNull(SecurityUtils.getUser(subject)),
											"Empty response received");
									});
									break;
								}	
							} else {
								break;
							}
						}

						messages.add(aiMessage);
						sessionService.run(() -> {
							for (var toolRequest : aiMessage.toolExecutionRequests()) {
								if (Thread.interrupted())
									throw new RuntimeException(new InterruptedException());

								var toolName = toolRequest.name();
								var errorMessage = taskChecker.preToolCall(toolName, calledTools);
								if (errorMessage != null) {
									messages.add(ToolExecutionResultMessage.from(toolRequest.id(), toolName, errorMessage));
									continue;
								}
								try {        
									var tool = tools.stream()
										.filter(it -> it.getSpecification().name().equals(toolName))
										.findFirst()
										.orElseThrow(() -> new ExplicitException("Tool not found: " + toolName));     
									tool.execute(subject, getToolArguments(toolRequest)).addToMessages(messages, toolRequest);
									calledTools.add(toolName);
								} catch (Throwable t) {
									ToolUtils.handleCallException(toolName, t);
								}
							}
						});
					}
				} catch (Throwable e) {
					sessionService.run(() -> {
						var user = Preconditions.checkNotNull(SecurityUtils.getUser(subject));
						var explicitException = ExceptionUtils.find(e, ExplicitException.class);
						if (explicitException != null) {
							task.getResponseHandler().onResponse(user, explicitException.getMessage());
						} else if (ExceptionUtils.find(e, InterruptedException.class) == null) {
							logger.error("Error running AI task", e);
							task.getResponseHandler().onResponse(user, "Error running AI task, check server log for details");
						}
					});
				} finally {
					managedFutureService.removeFuture(taskId);
				}
			});
			managedFutureService.addFuture(taskId, future, TIMEOUT_SECONDS, f -> {
				sessionService.run(() -> {
					task.getResponseHandler().onResponse(
						Preconditions.checkNotNull(SecurityUtils.getUser(subject)), 
						"Timed out getting response");
				});
			});
		});
	}

	@Override
	public File getUsersDir() {
		File usersDir = new File(Bootstrap.getSiteDir(), "users");
		FileUtils.createDir(usersDir);
		return usersDir;
	}

	@Override
	public File getUserDir(Long userId) {
		var userDir = new File(getUsersDir(), String.valueOf(userId));
		FileUtils.createDir(userDir);
		return userDir;
	}

	@Override
	public File getWorkspaceDataBaseDir(Long userId) {
		var baseDir = new File(getUserDir(userId), "workspace-data");
		FileUtils.createDir(baseDir);
		return baseDir;
	}

	@Override
	public File getWorkspaceDataDir(Long userId, String dataKey, boolean createIfNotExist) {
		var dataDir = new File(getWorkspaceDataBaseDir(userId), User.encodeWorkspaceDataKey(dataKey));
		if (createIfNotExist)
			FileUtils.createDir(dataDir);
		return dataDir;
	}

	@Override
	public boolean downloadWorkspaceData(Long userId, String dataKey, String path,
										 Consumer<InputStream> dataStreamHandler) {
		var dataDir = getWorkspaceDataDir(userId, dataKey, false);
		return read(User.getWorkspaceDataLockName(userId, dataKey), () -> {
			var pathIndexes = PathIndexUtils.read(dataDir);
			var pathIndex = pathIndexes.get(path);
			var pathFile = pathIndex != null ? new File(dataDir, String.valueOf(pathIndex)) : null;
			if (pathFile != null && pathFile.isFile()) {
				try (var is = new FileInputStream(pathFile)) {
					dataStreamHandler.accept(is);
					return true;
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
			} else {
				return false;
			}
		});
	}

	@Override
	public void uploadWorkspaceData(Long userId, String dataKey, String path,
									Consumer<OutputStream> dataStreamHandler) {
		write(User.getWorkspaceDataLockName(userId, dataKey), () -> {
			var dataDir = getWorkspaceDataDir(userId, dataKey, true);
			var pathIndexes = PathIndexUtils.read(dataDir);
			boolean isNew = !pathIndexes.containsKey(path);
			var pathIndex = PathIndexUtils.allocate(pathIndexes, path);
			var pathFile = new File(dataDir, String.valueOf(pathIndex));
			try (var os = new FileOutputStream(pathFile)) {
				dataStreamHandler.accept(os);
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
			if (isNew)
				PathIndexUtils.write(dataDir, pathIndexes);
		});
	}

	@Override
	public void notifyWorkspaceDataUploaded(Long userId, String dataKey) {
		var usersDir = getUsersDir();
		var dataDir = getWorkspaceDataDir(userId, dataKey, true);

		SiteSyncUtils.bumpVersions(usersDir, dataDir);

		var remoteServer = clusterService.getLocalServerAddress();
		clusterService.submitToAllServers(new ClusterTask<Void>() {
			@Serial
			private static final long serialVersionUID = 1L;

			@Override
			public Void call() throws Exception {
				var localServer = clusterService.getLocalServerAddress();
				if (!localServer.equals(remoteServer)) {
					var usersDir = getUsersDir();
					var dataDir = getWorkspaceDataDir(userId, dataKey, true);
					var syncPath = Bootstrap.getSiteDir().toPath()
							.relativize(dataDir.toPath()).toString();
					var lockName = User.getWorkspaceDataLockName(userId, dataKey);
					SiteSyncUtils.syncDirectory(remoteServer, syncPath,
							false, lockName, lockName);
					SiteSyncUtils.bumpVersions(usersDir, dataDir.getParentFile());
				}
				return null;	
			}

		});		
	}

	@Override
	public UserCache cloneCache() {
		return cache.clone();
	}
	
	@Transactional
	@Listen
	public void on(EntityPersisted event) {
		// Cache will be null when we run reset-admin-password command
		if (cache != null && event.getEntity() instanceof User) {
			var facade = ((User) event.getEntity()).getFacade();
			if (facade.getId() > 0)
				transactionService.runAfterCommit(() -> cache.put(facade.getId(), facade));
		}
	}

	@Transactional
	@Listen
	public void on(EntityRemoved event) {
		// Cache will be null when we run reset-admin-password command
		if (cache != null && event.getEntity() instanceof User) {
			var id = event.getEntity().getId();
			transactionService.runAfterCommit(() -> cache.remove(id));
		}
	}
	
	@Listen
	public void on(NodeStarted event) {
		requestToSync(event.getServer());
	}

    @Sessional
    @Listen
    public void on(SystemStarting event) {
		HazelcastInstance hazelcastInstance = clusterService.getHazelcastInstance();
		
        cache = new UserCache(hazelcastInstance.getReplicatedMap("userCache"));
		for (User user: query())
			cache.put(user.getId(), user.getFacade());
    }

	@Listen
	public void on(SystemStarted event) {
		var newestServer = SiteSyncUtils.findNewestServer("users");
		if (newestServer != null)
			requestToSync(newestServer);
	}

	private void requestToSync(String syncWithServer) {
		batchWorkExecutionService.submit(SYNC_WORKER, new SyncWork(SYNC_PRIORITY, syncWithServer));
	}

	public Object writeReplace() throws ObjectStreamException {
		return new ManagedSerializedForm(UserService.class);
	}

	private static class SyncWork extends Prioritized {

		final String syncWithServer;

		SyncWork(int priority, String syncWithServer) {
			super(priority);
			this.syncWithServer = syncWithServer;
		}
	}

}
