package io.onedev.server.notification;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Set;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.authz.Permission;
import org.junit.jupiter.api.Test;

import io.onedev.server.OneDev;
import io.onedev.server.event.project.codecomment.CodeCommentCreated;
import io.onedev.server.event.project.codecomment.CodeCommentReplyCreated;
import io.onedev.server.mail.MailService;
import io.onedev.server.markdown.MarkdownService;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.model.support.administration.emailtemplates.EmailTemplates;
import io.onedev.server.oem.OemUtils;
import io.onedev.server.service.CodeCommentMentionService;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.UserService;
import io.onedev.server.util.CodeCommentSnippet;

class CodeCommentNotificationManagerTest {

	@Test
	void includesSnippetsOnlyForReadersOnCommentsAndReplies() throws Exception {
		var manager = new CodeCommentNotificationManager();
		var mail = mock(MailService.class);
		var users = mock(UserService.class);
		FieldUtils.writeField(manager, "mailService", mail, true);
		FieldUtils.writeField(manager, "userService", users, true);
		FieldUtils.writeField(manager, "mentionService", mock(CodeCommentMentionService.class), true);

		var author = recipient(1L, "author", true);
		when(author.isNotifyOwnEvents()).thenReturn(true);
		var reader = recipient(2L, "reader", true);
		var guest = recipient(3L, "guest", false);
		when(users.findByName("reader")).thenReturn(reader);
		when(users.findByName("guest")).thenReturn(guest);
		var project = mock(Project.class);
		when(project.getPath()).thenReturn("team/app");
		var comment = mock(CodeComment.class, RETURNS_DEEP_STUBS);
		when(comment.getId()).thenReturn(42L);
		when(comment.getMark().getPath()).thenReturn("src/App.java");
		when(comment.getProject()).thenReturn(project);
		when(comment.getCompareContext().getPullRequest()).thenReturn(null);
		when(comment.getUser()).thenReturn(author);
		when(comment.getReplies()).thenReturn(List.of());
		when(comment.getStatusChangedBy()).thenReturn(null);
		var commentText = "Comment @reader @guest";
		when(comment.getContent()).thenReturn(commentText);
		when(comment.getSnippet()).thenReturn(new CodeCommentSnippet(3, List.of("x < y"), false));
		var reply = new CodeCommentReply();
		reply.setComment(comment);
		reply.setUser(author);
		reply.setContent("Reply @reader @guest");

		var created = new CodeCommentCreated(comment) {
			@Override public Project getProject() { return project; }
			@Override public User getUser() { return author; }
			@Override public CodeComment getComment() { return comment; }
			@Override public String getUrl() { return "https://example.org/comment"; }
		};
		var replied = new CodeCommentReplyCreated(reply) {
			@Override public Project getProject() { return project; }
			@Override public User getUser() { return author; }
			@Override public CodeComment getComment() { return comment; }
			@Override public CodeCommentReply getReply() { return reply; }
			@Override public String getUrl() { return "https://example.org/reply"; }
		};

		try (var app = mockStatic(OneDev.class); var oem = mockStatic(OemUtils.class)) {
			oem.when(OemUtils::getProductName).thenReturn("OneDev");
			var settings = mock(SettingService.class);
			when(settings.getEmailTemplates()).thenReturn(new EmailTemplates());
			app.when(() -> OneDev.getInstance(SettingService.class)).thenReturn(settings);
			app.when(() -> OneDev.getInstance(MailService.class)).thenReturn(mail);
			var markdown = mock(MarkdownService.class);
			when(markdown.renderRawHtml(anyString())).thenAnswer(it -> it.getArgument(0));
			when(markdown.convertToExternal(anyString(), eq(project))).thenAnswer(it -> it.getArgument(0));
			app.when(() -> OneDev.getInstance(MarkdownService.class)).thenReturn(markdown);

			for (var event : List.of(created, replied)) {
				if (event == replied)
					when(comment.getUser()).thenReturn(reader);
				clearInvocations(mail, comment);
				manager.on(event);
				var content = event == created ? commentText : reply.getContent();
				var title = event.getActivityTitle();
				var subject = "[Code Comment](" + title + ") team/app:src/App.java";
				var mentionedSubject = "[Code Comment](" + title + " & Mentioned You) team/app:src/App.java";
				var mentionedThread = "<mentioned-team/app-codecomment-42@onedev>";
				verify(mail).sendMailAsync(eq(Set.of("author@example.org")), any(), any(), eq(subject),
						contains("x &lt; y\n</pre>" + content), contains("3  x < y\n\n" + content),
						any(), any(), eq("<team/app-codecomment-42@onedev>"));
				verify(mail).sendMailAsync(eq(Set.of("reader@example.org")), any(), any(), eq(mentionedSubject),
						contains("x &lt; y\n</pre>" + content), contains("3  x < y\n\n" + content),
						any(), any(), eq(mentionedThread));
				verify(mail).sendMailAsync(eq(Set.of("guest@example.org")), any(), any(), eq(mentionedSubject),
						argThat(html -> html.contains(content) && !html.contains("<pre")),
						argThat(text -> text.contains(content) && !text.contains("x < y")), any(), any(), eq(mentionedThread));
				verify(mail, times(3)).sendMailAsync(any(), any(), any(), any(), any(), any(), any(), any(), any());
				verify(comment, times(1)).getSnippet();
				assertFalse(event.getBody().html().contains("<pre"));
			}

			when(author.isNotifyOwnEvents()).thenReturn(false);
			when(comment.getUser()).thenReturn(author);
			when(users.findByName("reader")).thenReturn(null);
			clearInvocations(mail, comment);
			manager.on(created);
			verify(comment, never()).getSnippet();
			verify(mail).sendMailAsync(eq(Set.of("guest@example.org")), any(), any(), any(),
					contains(commentText), contains(commentText), any(), any(), any());
		}
	}

	private User recipient(long id, String name, boolean canReadCode) {
		var user = mock(User.class, RETURNS_DEEP_STUBS);
		when(user.getId()).thenReturn(id);
		when(user.getPrimaryEmailAddress().isVerified()).thenReturn(true);
		when(user.getPrimaryEmailAddress().getValue()).thenReturn(name + "@example.org");
		when(user.asSubject().isPermitted(any(Permission.class))).thenReturn(canReadCode);
		return user;
	}

}
