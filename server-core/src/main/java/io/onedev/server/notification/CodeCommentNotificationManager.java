package io.onedev.server.notification;

import static io.onedev.server.notification.NotificationUtils.formatActivity;
import static io.onedev.server.notification.NotificationUtils.getCodeNotificationAddress;
import static io.onedev.server.notification.NotificationUtils.getEmailBody;
import static io.onedev.server.notification.NotificationUtils.getSubject;

import java.io.ObjectStreamException;
import java.io.Serializable;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.collect.Lists;

import io.onedev.commons.loader.ManagedSerializedForm;
import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.event.Listen;
import io.onedev.server.event.project.codecomment.CodeCommentCreated;
import io.onedev.server.event.project.codecomment.CodeCommentEdited;
import io.onedev.server.event.project.codecomment.CodeCommentEvent;
import io.onedev.server.event.project.codecomment.CodeCommentReplyCreated;
import io.onedev.server.exception.ExceptionUtils;
import io.onedev.server.mail.MailService;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.User;
import io.onedev.server.persistence.annotation.Transactional;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.CodeCommentMentionService;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.service.UserService;
import io.onedev.server.util.commenttext.MarkdownText;
import io.onedev.server.workspace.WorkspaceService;

@Singleton
public class CodeCommentNotificationManager implements Serializable {

	private static final Logger logger = LoggerFactory.getLogger(CodeCommentNotificationManager.class);

	@Inject
	private MailService mailService;

	@Inject
	private UserService userService;

	@Inject
	private CodeCommentMentionService mentionService;

	@Inject
	private CodeCommentReplyService replyService;

	@Inject
	private WorkspaceService workspaceService;

	@Transactional
	@Listen
	public void on(CodeCommentEvent event) {
		CodeComment comment = event.getComment();
		if (comment.getCompareContext().getPullRequest() == null && event.getUser().getType() != User.Type.SERVICE) {
			MarkdownText markdown = (MarkdownText) event.getCommentText();

			Collection<User> notifyUsers = new HashSet<>();

			notifyUsers.add(event.getUser());
			notifyUsers.add(comment.getUser());
			for (var reply : comment.getReplies()) {
				if (!reply.isDraft())
					notifyUsers.add(reply.getUser());
			}
			if (comment.getStatusChangedBy() != null)
				notifyUsers.add(comment.getStatusChangedBy());

			var mentionedUsers = new HashSet<User>();
			if (markdown != null) {
				for (String userName : markdown.getMentions()) {
					User mentionedUser = userService.findByName(userName);
					if (mentionedUser != null) {
						mentionService.mention(comment, mentionedUser);
						mentionedUsers.add(mentionedUser);
					}
				}
				notifyUsers.addAll(mentionedUsers);
			}

			if (event instanceof CodeCommentEdited)
				return;

			var addressesByMention = new HashMap<Boolean, Set<String>>();
			for (var recipient : notifyUsers) {
				if (recipient.getType() == User.Type.AI) {
					triggerAi(event, recipient, mentionedUsers.contains(recipient));
					continue;
				}
				if (recipient.getId() <= 0 || recipient.equals(event.getUser()) && !recipient.isNotifyOwnEvents())
					continue;
				var address = getCodeNotificationAddress(comment, recipient);
				if (address != null)
					addressesByMention.computeIfAbsent(mentionedUsers.contains(recipient), it -> new HashSet<>()).add(address);
			}

			if (!addressesByMention.isEmpty()) {
				String url = event.getUrl();
				String activityTitle = event.getActivityTitle();
				var summary = formatActivity(event);
				String thread = comment.getProject().getPath() + "-codecomment-" + comment.getId();

				var replyAddress = mailService.getCodeCommentReplyAddress(comment.getId());
				var body = getEmailBody(event, summary, url, replyAddress != null, null);
				addressesByMention.forEach((mentioned, addresses) -> {
					String subject = getSubject(comment, activityTitle, mentioned);
					String threadingReferences = "<" + (mentioned ? "mentioned-" : "") + thread + "@onedev>";
					mailService.sendMailAsync(addresses, Lists.newArrayList(), Lists.newArrayList(), subject,
							body.html(), body.text(), replyAddress, event.getUser().getDisplayName(), threadingReferences);
				});
			}
		}
	}

	private void triggerAi(CodeCommentEvent event, User ai, boolean mentioned) {
		if (!(event instanceof CodeCommentCreated || event instanceof CodeCommentReplyCreated))
			return;
		var author = event.getUser();
		if (author.getId() <= 0 || ai.equals(author))
			return;
		var comment = event.getComment();
		var reason = getIneligibilityReason(author, ai, comment);
		if (reason != null) {
			if (mentioned)
				reportFailure(ai, comment, reason);
			return;
		}

		var participants = event.getParticipatingUserIds();
		var limit = ai.getAiSetting().getMaxLoopCount();
		if (participants.stream().filter(ai.getId()::equals).count() >= limit) {
			reportFailure(ai, comment, "I reached the maximum awaken count of %d in the current event chain".formatted(limit));
			return;
		}

		try {
			workspaceService.workOnCodeComment(ai, comment, event.getDate(), participants);
		} catch (Exception e) {
			var explicit = ExceptionUtils.find(e, ExplicitException.class);
			if (explicit != null) {
				reportFailure(ai, comment, explicit.getMessage());
			} else {
				logger.error("Error starting AI work on code comment #{}", comment.getId(), e);
				reportFailure(ai, comment, "Failed to do the job, check server log for details");
			}
		}
	}

	private @Nullable String getIneligibilityReason(User author, User ai, CodeComment comment) {
		if (ai.isDisabled())
			return "I'm disabled, and cannot do the job";
		if (!author.isEntitledToAi(ai))
			return "@%s is not entitled to interact with me".formatted(author.getName());
		var project = comment.getProject();
		var subject = ai.asSubject();
		if (!SecurityUtils.canReadCode(subject, project))
			return "No permission to read code";
		if (!SecurityUtils.canCreateWorkspaces(subject, project))
			return project.isMaintenance() ? "No permission to create workspace while project is in maintenance"
					: "No permission to create workspace";
		if (comment.isCommitMissing())
			return "The commit referenced by this code comment is no longer available";
		return null;
	}

	private void reportFailure(User ai, CodeComment comment, String reason) {
		replyService.create(userService.getSystem(), comment, "On behalf of AI user \"%s\": %s".formatted(ai.getDisplayName(), reason));
	}

	public Object writeReplace() throws ObjectStreamException {
		return new ManagedSerializedForm(CodeCommentNotificationManager.class);
	}

}
