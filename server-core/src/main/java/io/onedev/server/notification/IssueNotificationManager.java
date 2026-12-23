package io.onedev.server.notification;

import static io.onedev.server.model.User.Type.AI;
import static io.onedev.server.notification.NotificationUtils.formatActivity;
import static io.onedev.server.notification.NotificationUtils.getEmailBody;
import static io.onedev.server.notification.NotificationUtils.getOnBehalfOf;
import static io.onedev.server.notification.NotificationUtils.getSubject;
import static io.onedev.server.notification.NotificationUtils.isListening;

import java.io.ObjectStreamException;
import java.io.Serial;
import java.io.Serializable;
import java.util.Collection;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.mail.internet.InternetAddress;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.base.Preconditions;
import com.google.common.collect.Lists;
import com.google.common.collect.Sets;

import io.onedev.commons.loader.ManagedSerializedForm;
import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.event.Listen;
import io.onedev.server.event.project.issue.IssueCommentCreated;
import io.onedev.server.event.project.issue.IssueEvent;
import io.onedev.server.event.project.issue.IssueOpened;
import io.onedev.server.event.project.issue.IssuesMoved;
import io.onedev.server.exception.ExceptionUtils;
import io.onedev.server.mail.MailService;
import io.onedev.server.model.Issue;
import io.onedev.server.model.IssueWatch;
import io.onedev.server.model.User;
import io.onedev.server.model.support.NamedQuery;
import io.onedev.server.model.support.QueryPersonalization;
import io.onedev.server.persistence.annotation.Transactional;
import io.onedev.server.search.entity.EntityQuery;
import io.onedev.server.search.entity.QueryWatchBuilder;
import io.onedev.server.search.entity.issue.IssueQuery;
import io.onedev.server.search.entity.issue.IssueQueryParseOption;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.EmailAddressService;
import io.onedev.server.service.IssueAuthorizationService;
import io.onedev.server.service.IssueCommentService;
import io.onedev.server.service.IssueMentionService;
import io.onedev.server.service.IssueQueryPersonalizationService;
import io.onedev.server.service.IssueService;
import io.onedev.server.service.IssueWatchService;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.UrlService;
import io.onedev.server.service.UserService;
import io.onedev.server.util.ProjectScope;
import io.onedev.server.util.commenttext.MarkdownText;
import io.onedev.server.workspace.WorkspaceService;
import io.onedev.server.xodus.VisitInfoService;

@Singleton
public class IssueNotificationManager implements Serializable {

	private static final Logger logger = LoggerFactory.getLogger(IssueNotificationManager.class);
	
	@Inject
	private MailService mailService;

	@Inject
	private EmailAddressService emailAddressService;

	@Inject
	private IssueAuthorizationService authorizationService;

	@Inject
	private IssueWatchService watchService;

	@Inject
	private UserService userService;

	@Inject
	private VisitInfoService userInfoManager;

	@Inject
	private IssueMentionService mentionService;

	@Inject
	private IssueQueryPersonalizationService queryPersonalizationService;

	@Inject
	private IssueService issueService;

	@Inject
	private IssueCommentService issueCommentService;

	@Inject
	private WorkspaceService workspaceService;

	@Inject
	private UrlService urlService;

	@Inject
	private SettingService settingService;

	private void setupWatches(Issue issue) {
		for (Map.Entry<User, Boolean> entry : new QueryWatchBuilder<Issue>() {

			@Override
			protected Issue getEntity() {
				return issue;
			}

			@Override
			protected Collection<? extends QueryPersonalization<?>> getQueryPersonalizations() {
				return queryPersonalizationService.query(new ProjectScope(issue.getProject(), true, true));
			}

			@Override
			protected EntityQuery<Issue> parse(String queryString) {
				IssueQueryParseOption option = new IssueQueryParseOption().withCurrentUserCriteria(true);
				return IssueQuery.parse(issue.getProject(), queryString, option, true);
			}

			@Override
			protected Collection<? extends NamedQuery> getNamedQueries() {
				return issue.getProject().getNamedIssueQueries();
			}

		}.getWatches().entrySet()) {
			if (SecurityUtils.canAccessIssue(entry.getKey().asSubject(), issue))
				watchService.watch(issue, entry.getKey(), entry.getValue());
		}

		for (Map.Entry<User, Boolean> entry : new QueryWatchBuilder<Issue>() {

			@Override
			protected Issue getEntity() {
				return issue;
			}

			@Override
			protected Collection<? extends QueryPersonalization<?>> getQueryPersonalizations() {
				return userService.query().stream().map(User::getIssueQueryPersonalization).collect(Collectors.toList());
			}

			@Override
			protected EntityQuery<Issue> parse(String queryString) {
				IssueQueryParseOption option = new IssueQueryParseOption().withCurrentUserCriteria(true);
				return IssueQuery.parse(null, queryString, option, true);
			}

			@Override
			protected Collection<? extends NamedQuery> getNamedQueries() {
				return settingService.getIssueSetting().getNamedQueries();
			}

		}.getWatches().entrySet()) {
			if (SecurityUtils.canAccessIssue(entry.getKey().asSubject(), issue))
				watchService.watch(issue, entry.getKey(), entry.getValue());
		}
	}
	
	private @Nullable String getIssueNotificationAddress(Issue issue, User recipient) {
		return NotificationUtils.getNotificationAddress(recipient, issue.getProject(), "issue #" + issue.getNumber(),
				subject -> SecurityUtils.canAccessIssue(subject, issue));
	}

	private String getSenderName(InternetAddress internetAddress) {
		var senderName = internetAddress.getPersonal();
		if (senderName == null)
			senderName = StringUtils.substringBefore(internetAddress.getAddress(), "@");
		return senderName;
	}
	
	@Transactional
	@Listen
	public void on(IssueEvent event) {
		if (event.isMinor() || !event.isSendNotifications())
			return;

		Issue issue = event.getIssue();
		User user = event.getUser();

		String url = event.getUrl();

		Collection<String> listeningEmailAddresses;
		if (event instanceof IssueOpened opened)
			listeningEmailAddresses = opened.getListeningEmailAddresses();
		else if (event instanceof IssueCommentCreated created)
			listeningEmailAddresses = created.getListeningEmailAddresses();
		else
			listeningEmailAddresses = new HashSet<>();

		var onBehalfOf = getOnBehalfOf(event);
		var senderName = onBehalfOf != null ? getSenderName(onBehalfOf)
				: user != null ? user.getDisplayName() : null;
		var summary = formatActivity(event, onBehalfOf);
		var activityTitle = event.getActivityTitle();

		setupWatches(issue);

		Collection<User> notifiedUsers = Sets.newHashSet();
		if (user != null) {
			if (!user.isNotifyOwnEvents())
				notifiedUsers.add(user); 
			if (!user.isSystem())
				watchService.watch(issue, user, true);
		}

		// Process groups first so their subject and thread win when a user appears in both.
		var fieldUsers = new LinkedHashMap<String, Collection<User>>();
		event.getNewGroups().forEach((field, group) -> fieldUsers.put(field, group.getMembers()));
		fieldUsers.putAll(event.getNewUsers());

		String replyAddress = mailService.getReplyAddress(issue);
		boolean replyable = replyAddress != null;
		for (var entry : fieldUsers.entrySet()) {
			String subject = getSubject(issue, entry.getKey() + ": You", false);
			String threadingReferences = String.format("<you-in-field-%s-%s@onedev>", entry.getKey(), issue.getUUID());
			for (User assignedUser: entry.getValue()) {
				watchService.watch(issue, assignedUser, true);
				authorizationService.authorize(issue, assignedUser);
				if (notifiedUsers.add(assignedUser)) {
					if (assignedUser.getType() != AI) {
						var emailAddress = getIssueNotificationAddress(issue, assignedUser);
						if (emailAddress != null) {
							var body = getEmailBody(event, summary, url, replyable, null);
							mailService.sendMailAsync(Sets.newHashSet(emailAddress),
									Lists.newArrayList(), Lists.newArrayList(), subject, 
									body.html(), body.text(),
									replyAddress, senderName, threadingReferences);
						}
					} else if (isAiEligible(null, issue, assignedUser, true) && canCreateWorkspace(assignedUser, issue, true)) { 
						workOnIssue(assignedUser, issue, event);
					}
				} 
			}
		}
		
		if (event.getCommentText() instanceof MarkdownText markdown) {
            for (String userName: markdown.getMentions()) {
				User mentionedUser = userService.findByName(userName);
				if (mentionedUser != null) {
					mentionService.mention(issue, mentionedUser);
					authorizationService.authorize(issue, mentionedUser);
					watchService.watch(issue, mentionedUser, true);
					if (notifiedUsers.add(mentionedUser)) {						
						if (mentionedUser.getType() != AI) {
							String subject = getSubject(issue, activityTitle, true);
							String threadingReferences = String.format("<mentioned-%s@onedev>", issue.getUUID());
							
							var emailAddress = getIssueNotificationAddress(issue, mentionedUser);
							if (emailAddress != null) {
								var body = getEmailBody(event, summary, url, replyable, null);
								mailService.sendMailAsync(Sets.newHashSet(emailAddress),
										Sets.newHashSet(), Sets.newHashSet(), subject, 
										body.html(), body.text(),
										replyAddress, senderName, threadingReferences);
							}
						} else if (user != null
								&& (!user.isSystem() || onBehalfOf != null)
								&& !user.equals(mentionedUser) 
								&& isAiEligible(user, issue, mentionedUser, true)
								&& canCreateWorkspace(mentionedUser, issue, true)) {
							workOnIssue(mentionedUser, issue, event);
						}
					}
				}
			}
		}

		Collection<String> bccEmailAddresses = new HashSet<>();
		
		if (user != null && !notifiedUsers.contains(user)) {
			var emailAddress = getIssueNotificationAddress(issue, user);
			if (emailAddress != null)
				bccEmailAddresses.add(emailAddress);
		}
		
		for (IssueWatch watch: issue.getWatches()) {
			Date visitDate = userInfoManager.getIssueVisitDate(watch.getUser(), issue);
			if (watch.isWatching()
					&& (visitDate == null || visitDate.before(event.getDate()))
					&& !watch.getUser().equals(user)
					&& !notifiedUsers.contains(watch.getUser())
					&& !isListening(listeningEmailAddresses, watch.getUser())) {
				if (watch.getUser().getType() != AI) {
					var emailAddress = getIssueNotificationAddress(issue, watch.getUser());
					if (emailAddress != null)
						bccEmailAddresses.add(emailAddress);
				} else if (event instanceof IssueCommentCreated
						&& user != null
						&& (!user.isSystem() || onBehalfOf != null)
						&& SecurityUtils.canAccessIssue(watch.getUser().asSubject(), issue)
						&& (watch.getUser().getAiSetting().isProactive() || !issue.getRoles(watch.getUser()).isEmpty())
						&& isAiEligible(user, issue, watch.getUser(), false) 
						&& canCreateWorkspace(watch.getUser(), issue, false)) {
					workOnIssue(watch.getUser(), issue, event);
				}
			}
		}
		
		var notifiedEmailAddresses = new HashSet<String>();
		for (var notifiedUser: notifiedUsers) {
			for (var emailAddress: notifiedUser.getEmailAddresses()) {
				if (emailAddress.isVerified())
					notifiedEmailAddresses.add(emailAddress.getValue());
			}
		}
		for (var participant: issue.getExternalParticipants()) {
			if (!listeningEmailAddresses.contains(participant.getAddress()) 
					&& !notifiedEmailAddresses.contains(participant.getAddress())) {
				// External addresses participate by invitation. A verified account must also have issue access.
				var owner = NotificationUtils.getVerifiedOwner(emailAddressService, participant.getAddress());
				if (owner == null || NotificationUtils.getAuthorizedSubject(owner, issue.getProject(),
						"issue #" + issue.getNumber(), subject -> SecurityUtils.canAccessIssue(subject, issue)) != null)
					bccEmailAddresses.add(participant.getAddress());
			}
		}

		if (!bccEmailAddresses.isEmpty()) {
			String subject = getSubject(issue, activityTitle, false);

			Unsubscribable unsubscribable = new Unsubscribable(mailService.getUnsubscribeAddress(issue));
			var body = getEmailBody(event, summary, url, replyable, unsubscribable);

			String threadingReferences = issue.getThreadingReferences();
			mailService.sendMailAsync(Sets.newHashSet(), Sets.newHashSet(), 
					bccEmailAddresses, subject, body.html(), body.text(),
					replyAddress, senderName, threadingReferences);
		}
	}

	private Pair<ObjectId, String> getWorkspaceCommitIdAndBranch(Issue issue) {
		String branch = issue.getBranch();									
		ObjectId commitId;
		if (branch == null) {
			commitId = issue.getFieldCommitId();
			if (commitId == null) 
				commitId = issue.getProject().getObjectId(Preconditions.checkNotNull(issue.getProject().getDefaultBranch()), true);
		} else {
			commitId = issue.getProject().getObjectId(branch, true);
		}
		return Pair.of(commitId, branch);
	}

	private void workOnIssue(User ai, Issue issue, IssueEvent event) {
		var participatingUserIds = event.getParticipatingUserIds();
		var maxLoopCount = ai.getAiSetting().getMaxLoopCount();
		var awakenCount = participatingUserIds.stream().filter(ai.getId()::equals).count();
		if (awakenCount >= maxLoopCount) {
			createComment(ai, issue, "I reached the maximum awaken count of %d in the current event chain"
					.formatted(maxLoopCount));
			return;
		}

		try {
			var commitAndBranch = getWorkspaceCommitIdAndBranch(issue);
			workspaceService.workOnIssue(ai, issue, commitAndBranch.getLeft(), commitAndBranch.getRight(),
					event.getDate(), participatingUserIds);
		} catch (Throwable t) {
			var explicitException = ExceptionUtils.find(t, ExplicitException.class);
			if (explicitException != null) {
				createComment(ai, issue, explicitException.getMessage());
			} else {
				logger.error("Error doing job via AI user", t);
				createComment(ai, issue, "Failed to do the job, check server log for details");
			}
		}
	}

	private void createComment(User ai, Issue issue, String comment) {
		issueCommentService.create(userService.getSystem(), issue,
				"On behalf of AI user \"%s\": %s".formatted(ai.getDisplayName(), comment));
	}

	@Transactional
	@Listen
	public void on(IssuesMoved event) {
		User user = event.getUser();
		var senderName = user != null ? user.getDisplayName() : null;
		var summary = event.getActivityDescription().format(senderName);
		for (var issueId: event.getIssueIds()) {
			var issue = issueService.load(issueId);
			setupWatches(issue);
			
			String replyAddress = mailService.getReplyAddress(issue);
			boolean replyable = replyAddress != null;

			Collection<String> bccEmailAddresses = new HashSet<>();
			for (IssueWatch watch : issue.getWatches()) {
				Date visitDate = userInfoManager.getIssueVisitDate(watch.getUser(), issue);
				if (watch.isWatching()
						&& (visitDate == null || visitDate.before(event.getDate()))
						&& !watch.getUser().equals(user)) {
					var emailAddress = getIssueNotificationAddress(issue, watch.getUser());
					if (emailAddress != null)
						bccEmailAddresses.add(emailAddress);
				}
			}

			if (!bccEmailAddresses.isEmpty()) {
				String subject = getSubject(issue, event.getActivityTitle(), false);
				
				var url = urlService.urlFor(issue, true);
				Unsubscribable unsubscribable = new Unsubscribable(mailService.getUnsubscribeAddress(issue));
				var body = getEmailBody(event, summary, url, replyable, unsubscribable);

				String threadingReferences = issue.getThreadingReferences();
				mailService.sendMailAsync(Sets.newHashSet(), Sets.newHashSet(),
						bccEmailAddresses, subject, body.html(), body.text(),
						replyAddress, senderName, threadingReferences);
			}
		}
	}
	
	private boolean canCreateWorkspace(User ai, Issue issue, boolean commentOnError) {
		if (!SecurityUtils.canCreateWorkspaces(ai.asSubject(), issue.getProject())) {			
			if (commentOnError) {
				if (issue.getProject().isMaintenance())
					createComment(ai, issue, "No permission to create workspace while project is in maintenance");
				else
					createComment(ai, issue, "No permission to create workspace");
			}
			return false;
		}
		if (issue.getProject().getDefaultBranch() == null) {
			if (commentOnError) 
				createComment(ai, issue, "I need to create workspace to do the job, but the project doesn't have code yet");				
			return false;
		}
		return true;
	}

	private boolean isAiEligible(@Nullable User user, Issue issue, User ai, boolean commentOnError) {
		if (ai.isDisabled()) {
			if (commentOnError) 
				createComment(ai, issue, "I'm disabled, and cannot do the job");				
			return false;
		} else if (user != null && user.getId() > 0) {
			if (user.isEntitledToAi(ai)) {
				return true;
			} else {
				if (commentOnError)
					createComment(ai, issue, "@%s is not entitled to interact with me".formatted(user.getName()));				
				return false;
			}
		} else {
			if (issue.getProject().isEntitledToAi(ai)) {
				return true;
			} else {
				if (commentOnError)
					createComment(ai, issue, "I'm not entitled to work on this project");				
				return false;
			}
		}
	}

	@Serial
    public Object writeReplace() throws ObjectStreamException {
		return new ManagedSerializedForm(IssueNotificationManager.class);
	}

}
