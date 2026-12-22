package io.onedev.server.notification;

import static io.onedev.server.notification.NotificationUtils.canReceiveFullBody;
import static io.onedev.server.notification.NotificationUtils.formatActivity;
import static io.onedev.server.notification.NotificationUtils.getEmailBody;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toSet;

import java.io.ObjectStreamException;
import java.io.Serializable;
import java.util.Collection;
import java.util.HashSet;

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

			var addressesByAccess = notifyUsers.stream()
					.filter(it -> it.getId() > 0
							&& it.getType() != User.Type.AI
							&& (!it.equals(event.getUser()) || it.isNotifyOwnEvents())
							&& it.getPrimaryEmailAddress() != null
							&& it.getPrimaryEmailAddress().isVerified())
					.collect(groupingBy(it -> canReceiveFullBody(event, it),
							groupingBy(mentionedUsers::contains,
									mapping(it -> it.getPrimaryEmailAddress().getValue(), toSet()))));

			if (!addressesByAccess.isEmpty() && !(event instanceof CodeCommentEdited)) {
				String url = event.getUrl();
				String activityTitle = event.getActivityTitle();
				var summary = formatActivity(event);
				String projectPath = event.getProject().getPath();
				String location = projectPath + ":" + comment.getMark().getPath();
				String thread = projectPath + "-codecomment-" + comment.getId();

				addressesByAccess.forEach((includeCode, addressesByMention) -> {
					var body = getEmailBody(event, summary, url, false, null, includeCode);
					addressesByMention.forEach((mentioned, addresses) -> {
						String subject = "[Code Comment](%s) %s".formatted(
								activityTitle + (mentioned ? " & Mentioned You" : ""), location);
						String threadingReferences = "<" + (mentioned ? "mentioned-" : "") + thread + "@onedev>";
						mailService.sendMailAsync(addresses, Lists.newArrayList(), Lists.newArrayList(), subject,
								body.html(), body.text(), null, event.getUser().getDisplayName(), threadingReferences);
					});
				});
			}
		}
	}

	public Object writeReplace() throws ObjectStreamException {
		return new ManagedSerializedForm(CodeCommentNotificationManager.class);
	}

}
