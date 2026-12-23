package io.onedev.server.mail;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Properties;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.authz.Permission;
import org.apache.shiro.authz.UnauthorizedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.EmailAddress;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.EmailAddressService;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.SettingService;

class CodeCommentMailTest {

	private static final String SYSTEM_ADDRESS = "notifications@example.org";

	private final DefaultMailService mail = new DefaultMailService();
	private final CodeCommentReplyService replies = mock(CodeCommentReplyService.class);
	private final CodeComment thread = new CodeComment();
	private final EmailAddress sender = new EmailAddress();
	private final User author = mock(User.class, RETURNS_DEEP_STUBS);
	private final MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));

	@BeforeEach
	void setUp() throws Exception {
		var settings = mock(SettingService.class, RETURNS_DEEP_STUBS);
		when(settings.getBrandingSetting().getEffectiveName()).thenReturn("OneDev");
		when(settings.getMailConnector().getSystemAddress()).thenReturn(SYSTEM_ADDRESS);
		var addresses = mock(EmailAddressService.class);
		sender.setOwner(author);
		sender.setVerificationCode(null);
		when(addresses.findByValue("author@example.org")).thenReturn(sender);
		when(author.asSubject().isPermitted(any(Permission.class))).thenReturn(true);
		var comments = mock(CodeCommentService.class);
		thread.setProject(mock(Project.class));
		when(comments.get(42L)).thenReturn(thread);
		FieldUtils.writeField(mail, "settingService", settings, true);
		FieldUtils.writeField(mail, "projectService", mock(ProjectService.class), true);
		FieldUtils.writeField(mail, "emailAddressService", addresses, true);
		FieldUtils.writeField(mail, "codeCommentService", comments, true);
		FieldUtils.writeField(mail, "codeCommentReplyService", replies, true);

		message.setHeader("From", "author@example.org");
		message.setHeader("To", mail.getCodeCommentReplyAddress(42L));
		message.setHeader("Message-ID", "<reply@example.org>");
		message.setText("Looks good\nOn Tuesday, Alice [OneDev] wrote:\n> Original comment");
	}

	@Test
	void postsOnlyNewContentOnceToTheAddressedThread() {
		mail.handleMessage(message, SYSTEM_ADDRESS);
		var result = ArgumentCaptor.forClass(CodeCommentReply.class);
		verify(replies).create(result.capture());
		var reply = result.getValue();
		assertSame(thread, reply.getComment());
		assertSame(author, reply.getUser());
		assertEquals("<reply@example.org>", reply.getMessageId());
		assertEquals("Looks good", mail.toPlainText(reply.getContent()).trim());
		assertFalse(reply.isDraft());

		when(replies.findByMessageId(reply.getMessageId())).thenReturn(reply);
		mail.handleMessage(message, SYSTEM_ADDRESS);
		verify(replies, times(1)).create(any());
	}

	@Test
	void rejectsUnverifiedSendersDraftsAndReadersWithoutAccess() {
		sender.setVerificationCode("pending");
		assertThrows(ExplicitException.class, () -> mail.handleMessage(message, SYSTEM_ADDRESS));
		sender.setVerificationCode(null);
		thread.setDraft(true);
		assertThrows(ExplicitException.class, () -> mail.handleMessage(message, SYSTEM_ADDRESS));
		thread.setDraft(false);
		when(author.asSubject().isPermitted(any(Permission.class))).thenReturn(false);
		assertThrows(UnauthorizedException.class, () -> mail.handleMessage(message, SYSTEM_ADDRESS));
		verifyNoInteractions(replies);
	}
}
