package io.onedev.server.notification;

import static io.onedev.server.notification.NotificationUtils.formatActivity;
import static io.onedev.server.notification.NotificationUtils.getCodeNotificationAddress;
import static io.onedev.server.notification.NotificationUtils.getEmailBody;
import static io.onedev.server.notification.NotificationUtils.getSubject;
import static java.util.stream.Collectors.toSet;

import java.io.ObjectStreamException;
import java.io.Serializable;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import com.google.common.collect.Lists;

import io.onedev.commons.loader.ManagedSerializedForm;
import io.onedev.server.event.Listen;
import io.onedev.server.event.project.codecomment.CodeCommentEdited;
import io.onedev.server.event.project.codecomment.CodeCommentEvent;
import io.onedev.server.mail.MailService;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.User;
import io.onedev.server.model.support.EntityComment;
import io.onedev.server.persistence.annotation.Transactional;
import io.onedev.server.service.CodeCommentMentionService;
import io.onedev.server.service.UserService;
import io.onedev.server.util.commenttext.MarkdownText;

@Singleton
public class CodeCommentNotificationManager implements Serializable {

	@Inject
	private MailService mailService;

	@Inject
	private UserService userService;

	@Inject
	private CodeCommentMentionService mentionService;

	@Transactional
	@Listen
	public void on(CodeCommentEvent event) {
		CodeComment comment = event.getComment();
		if (comment.getCompareContext().getPullRequest() == null && event.getUser().getType() != User.Type.SERVICE) {
			MarkdownText markdown = (MarkdownText) event.getCommentText();

			Collection<User> notifyUsers = new HashSet<>();

			notifyUsers.add(event.getUser());
			notifyUsers.add(comment.getUser());
			notifyUsers.addAll(comment.getReplies().stream().filter(it -> !it.isDraft()).map(EntityComment::getUser).collect(toSet()));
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
				if (recipient.getId() <= 0 || recipient.getType() == User.Type.AI
						|| recipient.equals(event.getUser()) && !recipient.isNotifyOwnEvents())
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

	public Object writeReplace() throws ObjectStreamException {
		return new ManagedSerializedForm(CodeCommentNotificationManager.class);
	}

}
