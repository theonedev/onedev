package io.onedev.server.notification;

import static org.mockito.Mockito.*;

import java.util.Date;
import java.util.List;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.authz.Permission;
import org.apache.shiro.subject.Subject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.event.project.codecomment.CodeCommentCreated;
import io.onedev.server.event.project.codecomment.CodeCommentEvent;
import io.onedev.server.event.project.codecomment.CodeCommentReplyCreated;
import io.onedev.server.event.project.codecomment.CodeCommentReplyEdited;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.model.support.AiSetting;
import io.onedev.server.model.support.CompareContext;
import io.onedev.server.security.permission.ProjectPermission;
import io.onedev.server.security.permission.ReadCode;
import io.onedev.server.service.CodeCommentMentionService;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.service.UserService;
import io.onedev.server.util.commenttext.MarkdownText;
import io.onedev.server.workspace.WorkspaceService;

class CodeCommentAiTest {

	private final CodeCommentNotificationManager manager = new CodeCommentNotificationManager();
	private final WorkspaceService workspaces = mock(WorkspaceService.class);
	private final CodeCommentReplyService replies = mock(CodeCommentReplyService.class);
	private final CodeComment comment = mock(CodeComment.class);
	private final User author = mock(User.class);
	private final User ai = mock(User.class);
	private final User system = mock(User.class);
	private final Subject subject = mock(Subject.class);
	private final Date date = new Date();

	@BeforeEach
	void setUp() throws Exception {
		var users = mock(UserService.class);
		FieldUtils.writeField(manager, "userService", users, true);
		FieldUtils.writeField(manager, "mentionService", mock(CodeCommentMentionService.class), true);
		FieldUtils.writeField(manager, "replyService", replies, true);
		FieldUtils.writeField(manager, "workspaceService", workspaces, true);
		when(users.getSystem()).thenReturn(system);
		when(users.findByName("bot")).thenReturn(ai);
		when(system.getId()).thenReturn(User.SYSTEM_ID);
		when(author.getId()).thenReturn(1L);
		when(author.isEntitledToAi(ai)).thenReturn(true);
		when(ai.getId()).thenReturn(2L);
		when(ai.getType()).thenReturn(User.Type.AI);
		when(ai.getAiSetting()).thenReturn(new AiSetting());
		when(ai.asSubject()).thenReturn(subject);
		when(subject.isPermitted(any(Permission.class))).thenReturn(true);
		when(comment.getUser()).thenReturn(author);
		when(comment.getProject()).thenReturn(mock(Project.class));
		when(comment.getCompareContext()).thenReturn(new CompareContext());
	}

	private <T extends CodeCommentEvent> T event(Class<T> type, String... mentions) {
		var event = mock(type);
		var text = mock(MarkdownText.class);
		when(text.getMentions()).thenReturn(List.of(mentions));
		when(event.getCommentText()).thenReturn(text);
		when(event.getComment()).thenReturn(comment);
		when(event.getUser()).thenReturn(author);
		when(event.getDate()).thenReturn(date);
		when(event.getParticipatingUserIds()).thenReturn(List.of(1L));
		return event;
	}

	@Test
	void mentionsAndRepliesToAiAuthorTriggerOncePerEvent() {
		manager.on(event(CodeCommentCreated.class, "bot"));
		when(comment.getUser()).thenReturn(ai);
		manager.on(event(CodeCommentReplyCreated.class, "bot"));
		manager.on(event(CodeCommentReplyCreated.class));
		verify(workspaces, times(3)).workOnCodeComment(ai, comment, date, List.of(1L));
		verifyNoMoreInteractions(workspaces);
		verifyNoInteractions(replies);
	}

	@Test
	void publishedReplyAuthorsAndLastStatusChangerReceiveFollowUpsWithoutProactiveMode() {
		var reply = new CodeCommentReply();
		reply.setUser(ai);
		reply.setDraft(true);
		when(comment.getReplies()).thenReturn(List.of(reply));
		manager.on(event(CodeCommentReplyCreated.class));
		verifyNoInteractions(workspaces, replies);

		reply.setDraft(false);
		manager.on(event(CodeCommentReplyCreated.class));
		verify(workspaces).workOnCodeComment(ai, comment, date, List.of(1L));

		when(comment.getReplies()).thenReturn(List.of());
		when(comment.getStatusChangedBy()).thenReturn(ai);
		manager.on(event(CodeCommentReplyCreated.class));
		verify(workspaces, times(2)).workOnCodeComment(ai, comment, date, List.of(1L));
	}

	@Test
	void skipsEditsSystemSelfServiceAndPullRequestEvents() {
		manager.on(event(CodeCommentReplyEdited.class, "bot"));
		for (var user : List.of(system, ai)) {
			var event = event(CodeCommentReplyCreated.class, "bot");
			when(event.getUser()).thenReturn(user);
			manager.on(event);
		}
		when(author.getType()).thenReturn(User.Type.SERVICE);
		manager.on(event(CodeCommentCreated.class, "bot"));
		when(author.getType()).thenReturn(User.Type.ORDINARY);
		comment.getCompareContext().setPullRequest(new PullRequest());
		manager.on(event(CodeCommentCreated.class, "bot"));
		verifyNoInteractions(workspaces, replies);
	}

	@Test
	void refusesIneligibleMentionsAndReportsInThread() {
		var event = event(CodeCommentCreated.class, "bot");
		when(ai.isDisabled()).thenReturn(true, false);
		manager.on(event);
		when(author.isEntitledToAi(ai)).thenReturn(false, true);
		manager.on(event);
		when(subject.isPermitted(any(Permission.class))).thenReturn(false);
		manager.on(event);
		when(subject.isPermitted(any(ProjectPermission.class)))
				.thenAnswer(it -> it.getArgument(0, ProjectPermission.class).getPrivilege() instanceof ReadCode);
		manager.on(event);
		when(subject.isPermitted(any(ProjectPermission.class))).thenReturn(true);
		when(comment.isCommitMissing()).thenReturn(true, false);
		manager.on(event);
		ai.getAiSetting().setMaxLoopCount(1);
		when(event.getParticipatingUserIds()).thenReturn(List.of(2L, 1L));
		manager.on(event);
		verifyNoInteractions(workspaces);
		for (var reason : List.of("disabled", "not entitled", "read code", "create workspace", "no longer available", "maximum awaken"))
			verify(replies).create(eq(system), eq(comment), contains(reason));
	}

	@Test
	void reportsWorkspaceFailureAsSystemReply() {
		doThrow(new ExplicitException("No applicable spec")).when(workspaces)
				.workOnCodeComment(ai, comment, date, List.of(1L));
		manager.on(event(CodeCommentReplyCreated.class, "bot"));
		verify(replies).create(eq(system), eq(comment), contains("No applicable spec"));
	}
}
