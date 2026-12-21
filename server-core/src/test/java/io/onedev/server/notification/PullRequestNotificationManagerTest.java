package io.onedev.server.notification;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.unbescape.html.HtmlEscape.escapeHtml5;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.authz.Permission;
import org.eclipse.jgit.lib.ObjectId;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.OneDev;
import io.onedev.server.event.project.pullrequest.PullRequestCodeCommentDraftsPublished;
import io.onedev.server.git.Blob;
import io.onedev.server.mail.MailService;
import io.onedev.server.markdown.MarkdownService;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestChange;
import io.onedev.server.model.PullRequestComment;
import io.onedev.server.model.PullRequestWatch;
import io.onedev.server.model.User;
import io.onedev.server.model.support.Mark;
import io.onedev.server.model.support.administration.emailtemplates.EmailTemplates;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestApproveData;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestRequestedForChangesData;
import io.onedev.server.oem.OemUtils;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.PullRequestMentionService;
import io.onedev.server.service.PullRequestWatchService;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.UrlService;
import io.onedev.server.service.UserService;
import io.onedev.server.util.CodeCommentDraft;
import io.onedev.server.workspace.WorkspaceService;
import io.onedev.server.xodus.VisitInfoService;

class PullRequestNotificationManagerTest {

	@ParameterizedTest
	@CsvSource({
			"true, Approved, approved",
			"false, Changes requested, requested-for-changes"
	})
	void collectsAllMentionsBeforeNotifyingSubmitterWatchersAndAi(
			boolean approved, String title, String threadId) throws Exception {
		var manager = new PullRequestNotificationManager();
		var mail = mock(MailService.class);
		var users = mock(UserService.class);
		var workspaces = mock(WorkspaceService.class);
		FieldUtils.writeField(manager, "mailService", mail, true);
		FieldUtils.writeField(manager, "userService", users, true);
		FieldUtils.writeField(manager, "mentionService", mock(PullRequestMentionService.class), true);
		FieldUtils.writeField(manager, "watchService", mock(PullRequestWatchService.class), true);
		FieldUtils.writeField(manager, "userInfoManager", mock(VisitInfoService.class), true);
		FieldUtils.writeField(manager, "workspaceService", workspaces, true);

		var request = mock(PullRequest.class, RETURNS_DEEP_STUBS);
		var project = mock(Project.class);
		when(request.getTargetProject()).thenReturn(project);
		when(request.getProject()).thenReturn(project);
		when(project.getDefaultBranch()).thenReturn("main");
		when(request.getTitle()).thenReturn("Fix login failure");
		when(request.getUUID()).thenReturn("pr-uuid");
		when(request.getReference().toString()).thenReturn("#123");
		when(request.getSourceProject()).thenReturn(null);
		var author = mock(User.class);
		when(author.getId()).thenReturn(1L);
		when(author.getDisplayName()).thenReturn("Alice");
		var submitter = recipient("bob@example.org");
		var watcher = recipient("carol@example.org");
		var ai = mock(User.class, RETURNS_DEEP_STUBS);
		when(ai.getId()).thenReturn(2L);
		when(ai.getType()).thenReturn(User.Type.AI);
		when(ai.getAiSetting().getMaxLoopCount()).thenReturn(3);
		when(author.isEntitledToAi(ai)).thenReturn(true);
		when(request.getSubmitter()).thenReturn(submitter);
		when(request.getMergeAssigneeAi()).thenReturn(ai);
		var watches = List.of(watch(submitter), watch(watcher), watch(ai));
		when(request.getWatches()).thenReturn(watches);
		when(users.findByName("bob")).thenReturn(submitter);
		when(users.findByName("assistant")).thenReturn(ai);

		var thread = new CodeComment();
		thread.setProject(project);
		thread.setContent("First @assistant");
		thread.setMark(Mark.of("hash", "a&b.java", new PlanarRange(1, 0, 4, 1)));
		var ident = thread.getMark().getBlobIdent();
		var source = "before\r\n  if (a < b) {\r\n    run();\r\n  }\r\n  omitted();";
		when(project.getBlob(ident, false)).thenReturn(new Blob(ident, ObjectId.zeroId(), source.getBytes(StandardCharsets.UTF_8)));
		var reply = new CodeCommentReply();
		reply.setContent("Last @bob @assistant");
		var change = new PullRequestChange();
		change.setData(approved ? new PullRequestApproveData() : new PullRequestRequestedForChangesData());
		var note = new PullRequestComment();
		note.setContent("Note @assistant");
		var drafts = List.of(new CodeCommentDraft(1L, null), new CodeCommentDraft(1L, 2L));
		var event = new PullRequestCodeCommentDraftsPublished(author, new Date(), request, change, note, drafts) {
			@Override public User getUser() { return author; }
			@Override public Project getProject() { return project; }
			@Override public PullRequest getRequest() { return request; }
			@Override public PullRequestChange getChange() { return change; }
			@Override public PullRequestComment getNote() { return note; }
		};

		try (var app = mockStatic(OneDev.class); var security = mockStatic(SecurityUtils.class);
				var oem = mockStatic(OemUtils.class)) {
			var comments = mock(CodeCommentService.class);
			var replies = mock(CodeCommentReplyService.class);
			var urls = mock(UrlService.class);
			var markdown = mock(MarkdownService.class);
			var mapper = new ObjectMapper();
			app.when(() -> OneDev.getInstance(ObjectMapper.class)).thenReturn(mapper);
			app.when(() -> OneDev.getInstance(CodeCommentService.class)).thenReturn(comments);
			app.when(() -> OneDev.getInstance(CodeCommentReplyService.class)).thenReturn(replies);
			app.when(() -> OneDev.getInstance(UrlService.class)).thenReturn(urls);
			app.when(() -> OneDev.getInstance(MarkdownService.class)).thenReturn(markdown);
			when(comments.load(1L)).thenReturn(thread);
			when(replies.load(2L)).thenReturn(reply);
			when(urls.urlFor(thread, true)).thenReturn("https://example.org/thread");
			when(urls.urlFor(reply, true)).thenReturn("https://example.org/thread#reply");
			when(markdown.renderRawHtml(anyString())).thenAnswer(it -> it.getArgument(0));
			when(markdown.convertToExternal(anyString(), eq(project))).thenAnswer(it -> it.getArgument(0));
			app.when(() -> OneDev.getInstance(MailService.class)).thenReturn(mail);
			security.when(() -> SecurityUtils.canCreateWorkspaces(ai.asSubject(), project)).thenReturn(true);
			security.when(() -> SecurityUtils.canReadCode(submitter.asSubject(), project)).thenReturn(false);
			oem.when(OemUtils::getProductName).thenReturn("OneDev");
			var settings = mock(SettingService.class);
			var templates = new EmailTemplates();
			templates.setPullRequestNotification("${eventSummary}\n${eventBody}");
			when(settings.getEmailTemplates()).thenReturn(templates);
			app.when(() -> OneDev.getInstance(SettingService.class)).thenReturn(settings);

			var detail = event.getActivityDetail();
			assertTrue(detail.getTextVersion().contains(thread.getContent()));
			assertTrue(detail.getTextVersion().contains(reply.getContent()));
			assertFalse(detail.getTextVersion().contains(note.getContent()));
			assertFalse(detail.getHtmlVersion().contains("<pre "));
			verify(project, never()).getBlob(ident, false);

			manager.on(event);
			var body = event.getBody();
			var decision = approved ? "approved" : "requested changes";
			assertEquals(decision, event.getLastActivity().getDescription());
			var summary = "Alice " + decision + " and published 1 code comment and 1 reply\n";

			verify(mail).sendMailAsync(argThat(to -> to.contains("bob@example.org")), any(), any(),
					eq("[PR #123] (" + title + " & Mentioned You) Fix login failure"),
					eq(escapeHtml5(summary) + body.html()), eq(summary + body.text()),
					any(), eq("Alice"), eq("<" + threadId + "-pr-uuid@onedev>"));
			verify(mail).sendMailAsync(any(), any(), argThat(bcc -> bcc.contains("carol@example.org") && bcc.size() == 1),
					eq("[PR #123] (" + title + ") Fix login failure"),
					contains("if (a &lt; b)"), contains("2  if (a < b) {\n3    run();\n4  }\n   …"), any(), any(), any());
			assertFalse(body.html().contains("run();"));
			assertFalse(body.text().contains("run();"));
			var renderer = mock(NotificationRenderer.class);
			event.renderBody(renderer, true);
			var order = inOrder(renderer);
			order.verify(renderer).comment(event.getCommentText());
			order.verify(renderer).file(startsWith("Comment on "), eq("https://example.org/thread"));
			order.verify(renderer).snippet(thread.getSnippet());
			order.verify(renderer).comment(event.draftTexts().get(0));
			order.verify(renderer).file(startsWith("Reply on "), eq("https://example.org/thread#reply"));
			order.verify(renderer).snippet(thread.getSnippet());
			order.verify(renderer).comment(event.draftTexts().get(1));
			verifyNoMoreInteractions(renderer);

			var fullBody = event.getBodyWithCode();
			assertTrue(fullBody.html().startsWith(note.getContent()));
			assertTrue(fullBody.text().startsWith(note.getContent()));
			var text = fullBody.text();
			assertTrue(text.indexOf("run();") > 0);
			assertTrue(text.indexOf(thread.getContent()) > text.indexOf("run();"));
			assertTrue(text.lastIndexOf("run();") > text.indexOf(thread.getContent()));
			assertTrue(text.indexOf(reply.getContent()) > text.lastIndexOf("run();"));
			assertFalse(text.contains("omitted();"));
			assertEquals(2, fullBody.html().split("<pre ").length - 1);
			verify(project, times(1)).getBlob(ident, false);
			verify(mail, times(2)).sendMailAsync(any(), any(), any(), any(), any(), any(), any(), any(), any());
			verify(workspaces).workOnPullRequest(eq(ai), eq(request), any(), any(), any(), any());
			verifyNoMoreInteractions(workspaces);
			assertTrue(body.html().contains("a&amp;b.java"));
			assertTrue(body.html().contains("thread#reply"));
			assertEquals(note.getContent() + "\n\n" + detail.getTextVersion(), body.text());
			assertTrue(body.text().indexOf(thread.getContent()) > 0);
			assertTrue(body.text().indexOf(reply.getContent()) > body.text().indexOf(thread.getContent()));
		}
	}

	private User recipient(String address) {
		var user = mock(User.class, RETURNS_DEEP_STUBS);
		when(user.getPrimaryEmailAddress().isVerified()).thenReturn(true);
		when(user.getPrimaryEmailAddress().getValue()).thenReturn(address);
		return user;
	}

	private PullRequestWatch watch(User user) {
		when(user.asSubject().isPermitted(any(Permission.class))).thenReturn(true);
		var watch = new PullRequestWatch();
		watch.setUser(user);
		watch.setWatching(true);
		return watch;
	}
}
