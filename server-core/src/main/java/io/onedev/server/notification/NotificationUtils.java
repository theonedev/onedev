package io.onedev.server.notification;

import java.util.Collection;
import java.util.HashMap;

import jakarta.mail.internet.InternetAddress;

import org.eclipse.jgit.revwalk.RevCommit;
import org.jspecify.annotations.Nullable;
import org.unbescape.html.HtmlEscape;

import io.onedev.server.OneDev;
import io.onedev.server.event.project.ActivityEvent;
import io.onedev.server.event.project.CodeSnippetSupport;
import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.event.project.RefUpdated;
import io.onedev.server.event.project.build.BuildEvent;
import io.onedev.server.event.project.issue.IssueCommentCreated;
import io.onedev.server.event.project.issue.IssueEvent;
import io.onedev.server.event.project.issue.IssueOpened;
import io.onedev.server.event.project.pack.PackEvent;
import io.onedev.server.event.project.pullrequest.PullRequestEvent;
import io.onedev.server.event.project.workspace.WorkspaceEvent;
import io.onedev.server.git.GitUtils;
import io.onedev.server.model.Build;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.EmailAddress;
import io.onedev.server.model.Issue;
import io.onedev.server.model.Pack;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.model.support.administration.emailtemplates.EmailTemplates;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.SettingService;
import io.onedev.server.util.EmailAddressUtils;
import io.onedev.server.web.asset.emoji.Emojis;

public class NotificationUtils {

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

	public static boolean canReceiveFullBody(ProjectEvent event, User recipient) {
		return !(event instanceof CodeSnippetSupport)
				|| SecurityUtils.canReadCode(recipient.asSubject(), event.getProject());
	}

	public static NotificationBody getEmailBody(ProjectEvent event, String summary, String url,
			boolean replyable, @Nullable Unsubscribable unsubscribable) {
		return getEmailBody(event, summary, url, replyable, unsubscribable, false);
	}

	/** The caller must authorize the recipients before opting into code snippets. */
	public static NotificationBody getEmailBody(ProjectEvent event, String summary, String url,
			boolean replyable, @Nullable Unsubscribable unsubscribable, boolean includeCode) {
		var body = includeCode && event instanceof CodeSnippetSupport support
				? support.getBodyWithCode()
				: event.getBody();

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
		} else if (event instanceof WorkspaceEvent workspaceEvent) {
			template = templates.getWorkspaceNotification();
			bindings.put("workspace", workspaceEvent.getWorkspace());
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
