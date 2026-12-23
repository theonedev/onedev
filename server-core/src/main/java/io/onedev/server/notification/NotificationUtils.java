package io.onedev.server.notification;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

import jakarta.mail.internet.InternetAddress;

import org.apache.shiro.subject.Subject;
import org.eclipse.jgit.revwalk.RevCommit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.unbescape.html.HtmlEscape;

import io.onedev.server.OneDev;
import io.onedev.server.event.project.ActivityEvent;
import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.event.project.RefUpdated;
import io.onedev.server.event.project.build.BuildEvent;
import io.onedev.server.event.project.issue.IssueCommentCreated;
import io.onedev.server.event.project.issue.IssueEvent;
import io.onedev.server.event.project.issue.IssueOpened;
import io.onedev.server.event.project.pack.PackEvent;
import io.onedev.server.event.project.pullrequest.PullRequestEvent;
import io.onedev.server.git.GitUtils;
import io.onedev.server.model.Build;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.EmailAddress;
import io.onedev.server.model.Issue;
import io.onedev.server.model.Pack;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.model.support.NamedQuery;
import io.onedev.server.model.support.ProjectBelonging;
import io.onedev.server.model.support.QueryPersonalization;
import io.onedev.server.model.support.administration.emailtemplates.EmailTemplates;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.EmailAddressService;
import io.onedev.server.service.SettingService;
import io.onedev.server.util.EmailAddressUtils;
import io.onedev.server.web.asset.emoji.Emojis;

import static java.util.Objects.requireNonNull;

public class NotificationUtils {

	private static final Logger logger = LoggerFactory.getLogger(NotificationUtils.class);

	static @Nullable InternetAddress getOnBehalfOf(IssueEvent event) {
		if (event instanceof IssueOpened opened)
			return opened.getIssue().getOnBehalfOf();
		if (event instanceof IssueCommentCreated created)
			return created.getComment().getOnBehalfOf();
		return null;
	}

	static String formatActivity(ActivityEvent event) {
		return formatActivity(event, event instanceof IssueEvent issueEvent ? getOnBehalfOf(issueEvent) : null);
	}

	static String formatActivity(ActivityEvent event, @Nullable InternetAddress onBehalfOf) {
		if (onBehalfOf != null)
			return event.getActivityDescription().format(EmailAddressUtils.describe(onBehalfOf, false));
		var user = event.getUser();
		return event.getActivityDescription().format(user != null ? user.getDisplayName() : null);
	}

	static String formatBuildTitle(Build build) {
		var job = build.getJobName();
		if (build.getVersion() != null)
			job += "/" + build.getVersion();
		var title = "[Build %s] (%s) %s on ".formatted(build.getReference(), job, build.getStatus());
		if (build.getBranch() != null)
			return title + "branch " + build.getBranch();
		else if (build.getTag() != null)
			return title + "tag " + build.getTag();
		else if (build.getRequest() != null)
			return title + "pull request " + build.getRequest().getReference();
		else
			return title + "ref " + build.getRefName();
	}

	static String formatBuildSummary(Build build) {
		var summary = "Commit " + GitUtils.abbreviateSHA(build.getCommitHash());
		var commit = build.getProject().getRevCommit(build.getCommitId(), false);
		if (commit != null) {
			var message = commit.getShortMessage();
			if (!message.isBlank())
				return summary + " — " + message;
		}
		return summary;
	}

	static String formatCommitTitle(RefUpdated event, RevCommit commit) {
		return "[Commit %s:%s] (%s) %s".formatted(event.getProject().getPath(),
				GitUtils.abbreviateSHA(commit.name()), event.getActivityTitle(), commit.getShortMessage());
	}

	static String formatCommitSummary(RefUpdated event, RevCommit commit) {
		var preposition = GitUtils.ref2tag(event.getRefName()) != null ? "on" : "with";
		return "%s %s a commit by %s".formatted(
				event.getActivityDescription().withoutActor(), preposition, commit.getAuthorIdent().getName());
	}

	static String formatPackageTitle(Pack pack) {
		return "[%s Package] %s is published".formatted(pack.getType(), pack.getReference(true));
	}

	static String formatPackagePublication(Pack pack) {
		var build = pack.getBuild();
		if (build != null)
			return "Package published via build " + build.getReference();
		else
			return "Package published by user " + pack.getUser().getDisplayName();
	}

	static String getSubject(Issue issue, String activityTitle, boolean mentioned) {
		return formatSubject("Issue " + issue.getReference(), issue.getTitle(), activityTitle, mentioned);
	}

	static String getSubject(PullRequest request, String activityTitle, boolean mentioned) {
		return formatSubject("PR " + request.getReference(), request.getTitle(), activityTitle, mentioned);
	}

	static String getSubject(CodeComment comment, String activityTitle, boolean mentioned) {
		return "[Code Comment](%s) %s:%s".formatted(activityTitle + (mentioned ? " & Mentioned You" : ""),
				comment.getProject().getPath(), comment.getMark().getPath());
	}

	private static String formatSubject(String reference, String title, String activityTitle, boolean mentioned) {
		return "[%s] (%s) %s".formatted(reference, activityTitle + (mentioned ? " & Mentioned You" : ""),
				Emojis.getInstance().apply(title));
	}

	private static @Nullable NamedQuery resolveSubscription(String name, Collection<? extends NamedQuery> personalQueries,
			Function<String, @Nullable NamedQuery> findCommonQuery) {
		var personalName = NamedQuery.getPersonalName(name);
		if (personalName != null)
			return NamedQuery.find(personalQueries, personalName);

		// A personal query hides the common query of the same name even without a subscription.
		var commonName = NamedQuery.getCommonName(name);
		if (commonName != null && NamedQuery.find(personalQueries, commonName) == null)
			return findCommonQuery.apply(commonName);
		return null;
	}

	/** Combine matching project and global subscriptions before checking each recipient's permission. */
	static void collectSubscriber(QueryPersonalization<?> personalization, Function<String, @Nullable NamedQuery> findCommonQuery,
			Set<User> recipients, Predicate<@Nullable String> matches, String topic) {
		var names = requireNonNull(personalization.getQuerySubscriptionSupport()).getQuerySubscriptions();
		var user = personalization.getUser();
		if (names.isEmpty() || recipients.contains(user))
			return;

		var queries = new HashSet<@Nullable String>();
		for (var name : names) {
			var query = resolveSubscription(name, personalization.getQueries(), findCommonQuery);
			if (query != null)
				queries.add(query.getQuery());
		}

		User.push(user);
		try {
			for (var query : queries) {
				try {
					if (matches.test(query)) {
						recipients.add(user);
						break;
					}
				} catch (Exception e) {
					logger.error("Error processing subscription (user: {}, topic: {}, query: {})",
							user.getName(), topic, query, e);
				}
			}
		} finally {
			User.pop();
		}
	}

	static @Nullable User getVerifiedOwner(EmailAddressService emailAddresses, String address) {
		var email = emailAddresses.findByValue(address);
		return email != null && email.isVerified() ? email.getOwner() : null;
	}

	static Map<String, User> getSubscriptionRecipients(Collection<User> users) {
		var recipients = new HashMap<String, User>();
		for (var user : users) {
			var address = user.getPrimaryEmailAddress();
			if (address != null && address.isVerified()
					&& !address.getValue().equalsIgnoreCase(User.getSystemNoreplyEmailAddress()))
				recipients.put(address.getValue(), user);
		}
		return recipients;
	}

	/** Explicit recipients such as Git authors may only have anonymous access. */
	static Map<String, @Nullable User> resolveRecipients(EmailAddressService emailAddresses, Collection<String> emails) {
		var recipients = new HashMap<String, @Nullable User>();
		for (var email : emails) {
			if (!email.equalsIgnoreCase(User.getSystemNoreplyEmailAddress()))
				recipients.put(email, getVerifiedOwner(emailAddresses, email));
		}
		return recipients;
	}

	static @Nullable Subject getAuthorizedSubject(@Nullable User recipient, Project project, String topic,
			Predicate<Subject> canAccess) {
		var subject = recipient != null ? recipient.asSubject() : SecurityUtils.asAnonymous();
		if (canAccess.test(subject))
			return subject;
		logger.warn("Skipping notification for {} because recipient '{}' lacks permission in project '{}'",
				topic, recipient != null ? recipient.getName() : "anonymous", project.getPath());
		return null;
	}

	static @Nullable String getNotificationAddress(User recipient, Project project, String topic,
			Predicate<Subject> canAccess) {
		var address = recipient.getPrimaryEmailAddress();
		if (address == null || !address.isVerified()
				|| getAuthorizedSubject(recipient, project, topic, canAccess) == null)
			return null;
		return address.getValue();
	}

	static @Nullable String getCodeNotificationAddress(ProjectBelonging entity, User recipient) {
		var project = entity.getProject();
		var topic = entity instanceof PullRequest request
				? "pull request #" + request.getNumber()
				: "code comment #" + entity.getId();
		return getNotificationAddress(recipient, project, topic, subject -> SecurityUtils.canReadCode(subject, project));
	}

	/** Callers must check each recipient's permission before sending entity notifications. */
	public static NotificationBody getEmailBody(ProjectEvent event, String summary, String url,
			boolean replyable, @Nullable Unsubscribable unsubscribable) {
		var body = event.getBody();

		var bindings = new HashMap<String, Object>();
		bindings.put("event", event);
		bindings.put("eventUrl", url);
		bindings.put("replyable", replyable);
		bindings.put("unsubscribable", unsubscribable);

		var templates = OneDev.getInstance(SettingService.class).getEmailTemplates();
		String template = null;
		if (event instanceof IssueEvent issueEvent) {
			template = templates.getIssueNotification();
			bindings.put("issue", issueEvent.getIssue());
		} else if (event instanceof PullRequestEvent requestEvent) {
			template = templates.getPullRequestNotification();
			bindings.put("pullRequest", requestEvent.getRequest());
		} else if (event instanceof BuildEvent buildEvent) {
			template = templates.getBuildNotification();
			bindings.put("build", buildEvent.getBuild());
		} else if (event instanceof PackEvent packEvent) {
			template = templates.getPackNotification();
			bindings.put("pack", packEvent.getPack());
		} else if (event instanceof RefUpdated refUpdated) {
			template = templates.getCommitNotification();
			bindings.put("commit", refUpdated.getProject().getRevCommit(refUpdated.getNewCommitId(), true));
		}
		if (template == null)
			template = EmailTemplates.DEFAULT_NOTIFICATION;

		bindings.put("eventSummary", HtmlEscape.escapeHtml5(summary));
		bindings.put("eventBody", body != null ? body.html() : null);
		var html = EmailTemplates.evalTemplate(true, template, bindings);
		bindings.put("eventSummary", summary);
		bindings.put("eventBody", body != null ? body.text() : null);
		var text = EmailTemplates.evalTemplate(false, template, bindings);
		return new NotificationBody(html, text);
	}

	public static boolean isListening(Collection<String> listeningEmailAddresses, User user) {
		for (EmailAddress emailAddress: user.getEmailAddresses()) {
			if (emailAddress.isVerified() && listeningEmailAddresses.contains(emailAddress.getValue()))
				return true;
		}
		return false;
	}
	
}
