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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.OneDev;
import io.onedev.server.event.project.pullrequest.PullRequestChanged;
import io.onedev.server.event.project.pullrequest.PullRequestCodeCommentCreated;
import io.onedev.server.event.project.pullrequest.PullRequestCodeCommentDraftsPublished;
import io.onedev.server.event.project.pullrequest.PullRequestCodeCommentReplyCreated;
import io.onedev.server.event.project.pullrequest.PullRequestOpened;
import io.onedev.server.git.Blob;
import io.onedev.server.mail.MailService;
import io.onedev.server.markdown.MarkdownService;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestAssignment;
import io.onedev.server.model.PullRequestChange;
import io.onedev.server.model.PullRequestComment;
import io.onedev.server.model.PullRequestReview;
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
import io.onedev.server.util.commenttext.MarkdownText;
import io.onedev.server.util.commenttext.PlainText;
import io.onedev.server.workspace.WorkspaceService;
import io.onedev.server.xodus.VisitInfoService;

class PullRequestNotificationManagerTest {

	@Test
	void skipsDirectRecipientsAndWatchersWithoutCodeReadPermissionOnOrdinaryEvents() throws Exception {
		var manager = new PullRequestNotificationManager();
		var mail = mock(MailService.class);
		var users = mock(UserService.class);
		FieldUtils.writeField(manager, "mailService", mail, true);
		FieldUtils.writeField(manager, "userService", users, true);
		FieldUtils.writeField(manager, "mentionService", mock(PullRequestMentionService.class), true);
		FieldUtils.writeField(manager, "watchService", mock(PullRequestWatchService.class), true);
		FieldUtils.writeField(manager, "userInfoManager", mock(VisitInfoService.class), true);

		var request = mock(PullRequest.class, RETURNS_DEEP_STUBS);
		var project = mock(Project.class);
		when(project.getPath()).thenReturn("team/app");
		when(request.getProject()).thenReturn(project);
		when(request.getTargetProject()).thenReturn(project);
		when(request.getNumber()).thenReturn(123L);
		when(request.getReference().toString()).thenReturn("#123");
		when(request.getTitle()).thenReturn("Fix login failure");
		when(request.getMergeAssigneeAi()).thenReturn(null);
		var submitter = recipient("submitter@example.org");
		when(submitter.isNotifyOwnEvents()).thenReturn(true);
		when(request.getSubmitter()).thenReturn(submitter);
		var assignment = new PullRequestAssignment();
		assignment.setUser(recipient("assignee@example.org"));
		when(request.getAssignments()).thenReturn(List.of(assignment));
		var review = new PullRequestReview();
		review.setUser(recipient("reviewer@example.org"));
		when(request.getReviews()).thenReturn(List.of(review));
		var guest = recipient("guest@example.org");
		when(users.findByName("guest")).thenReturn(guest);
		var guestWatch = new PullRequestWatch();
		guestWatch.setUser(guest);
		guestWatch.setWatching(true);
		var readerWatch = watch(recipient("reader@example.org"));
		when(request.getWatches()).thenReturn(List.of(guestWatch, readerWatch));

		var description = mock(MarkdownText.class);
		when(description.getMentions()).thenReturn(List.of("guest"));
		when(description.getPlainContent()).thenReturn("Hello @guest");
		when(description.getHtmlContent()).thenReturn("Hello @guest");
		var opened = new PullRequestOpened(request) {
			@Override public PullRequest getRequest() { return request; }
			@Override public User getUser() { return submitter; }
			@Override public String getUrl() { return "https://example.org/pr"; }
			@Override protected MarkdownText newCommentText() { return description; }
		};
		var change = new PullRequestChange();
		change.setRequest(request);
		change.setData(new PullRequestApproveData());
		var approved = new PullRequestChanged(change, null) {
			@Override public PullRequest getRequest() { return request; }
			@Override public PullRequestChange getChange() { return change; }
			@Override public String getUrl() { return "https://example.org/pr"; }
		};
		try (var app = mockStatic(OneDev.class); var oem = mockStatic(OemUtils.class)) {
			oem.when(OemUtils::getProductName).thenReturn("OneDev");
			var settings = mock(SettingService.class);
			when(settings.getEmailTemplates()).thenReturn(new EmailTemplates());
			app.when(() -> OneDev.getInstance(SettingService.class)).thenReturn(settings);
			for (var event : List.of(opened, approved)) {
				clearInvocations(mail);
				manager.on(event);
				verify(mail).sendMailAsync(argThat(to -> to.isEmpty()), any(),
						argThat(bcc -> bcc.size() == 1 && bcc.contains("reader@example.org")),
						any(), any(), any(), any(), any(), any());
				verify(mail, times(1)).sendMailAsync(any(), any(), any(), any(), any(), any(), any(), any(), any());
			}
		}
	}

	@Test
	void singleCommentsAndRepliesUseTheThreadReplyAddressWithoutAnInlineLink() throws Exception {
		var manager = new PullRequestNotificationManager();
		var mail = mock(MailService.class);
		FieldUtils.writeField(manager, "mailService", mail, true);
		FieldUtils.writeField(manager, "userService", mock(UserService.class), true);
		FieldUtils.writeField(manager, "userInfoManager", mock(VisitInfoService.class), true);

		var thread = mock(CodeComment.class);
		when(thread.getId()).thenReturn(42L);
		when(thread.getFileLocation()).thenReturn("App.java:10");
		var reply = new CodeCommentReply();
		reply.setId(57L);
		reply.setComment(thread);
		var request = mock(PullRequest.class, RETURNS_DEEP_STUBS);
		var project = mock(Project.class);
		when(request.getTargetProject()).thenReturn(project);
		when(request.getProject()).thenReturn(project);
		when(request.getTitle()).thenReturn("Fix login failure");
		when(request.getReference().toString()).thenReturn("#123");
		var watcher = watch(recipient("reader@example.org"));
		when(request.getWatches()).thenReturn(List.of(watcher));
		var created = new PullRequestCodeCommentCreated(request, thread) {
			@Override public PullRequest getRequest() { return request; }
			@Override public String getUrl() { return "https://example.org/thread"; }
			@Override public CodeComment getComment() { return thread; }
			@Override protected PlainText newCommentText() { return new PlainText("Please review"); }
		};
		var replied = new PullRequestCodeCommentReplyCreated(request, reply) {
			@Override public PullRequest getRequest() { return request; }
			@Override public String getUrl() { return "https://example.org/thread#reply"; }
			@Override public CodeComment getComment() { return thread; }
			@Override protected PlainText newCommentText() { return new PlainText("Looks good"); }
		};
		try (var app = mockStatic(OneDev.class); var oem = mockStatic(OemUtils.class)) {
			oem.when(OemUtils::getProductName).thenReturn("OneDev");
			var settings = mock(SettingService.class);
			when(settings.getEmailTemplates()).thenReturn(new EmailTemplates());
			app.when(() -> OneDev.getInstance(SettingService.class)).thenReturn(settings);
			app.when(() -> OneDev.getInstance(MailService.class)).thenReturn(mail);
			var address = "notifications+codecomment~42@example.org";
			when(mail.getCodeCommentReplyAddress(42L)).thenReturn(address);
			for (var event : List.of(created, replied)) {
				clearInvocations(mail);
				manager.on(event);
				verify(mail).sendMailAsync(any(), any(), any(), any(),
						argThat(html -> html.contains("Reply to this email") && !html.contains("mailto:")),
						argThat(text -> text.contains("Reply to this email") && !text.contains(address)),
						eq(address), any(), any());
			}
		}
	}

	@ParameterizedTest
	@CsvSource({
			"true, Approved, approved, true",
			"false, Changes requested, requested-for-changes, true",
			"true, Approved, approved, false"
	})
	void collectsAllMentionsBeforeNotifyingSubmitterWatchersAndAi(
			boolean approved, String title, String threadId, boolean submitterCanRead) throws Exception {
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
		when(mail.getReplyAddress(request)).thenReturn("notifications+pullrequest~123@example.org");
		var address = "notifications+codecomment~1@example.org";
		var otherAddress = "notifications+codecomment~3@example.org";
		when(mail.getCodeCommentReplyAddress(1L)).thenReturn(address);
		when(mail.getCodeCommentReplyAddress(3L)).thenReturn(otherAddress);
		when(request.getProject()).thenReturn(project);
		when(project.getDefaultBranch()).thenReturn("main");
		when(request.getNumber()).thenReturn(123L);
		when(project.getPath()).thenReturn("team/app");
		when(request.getTitle()).thenReturn("Fix login failure");
		when(request.getUUID()).thenReturn("pr-uuid");
		when(request.getReference().toString()).thenReturn("#123");
		when(request.getSourceProject()).thenReturn(null);
		var author = mock(User.class);
		when(author.getId()).thenReturn(1L);
		when(author.getDisplayName()).thenReturn("Alice");
		var submitter = recipient("bob@example.org");
		var watcher = recipient("carol@example.org");
		var guest = recipient("guest@example.org");
		var formerReader = recipient("former@example.org");
		var ai = mock(User.class, RETURNS_DEEP_STUBS);
		when(ai.getId()).thenReturn(2L);
		when(ai.getType()).thenReturn(User.Type.AI);
		when(ai.getAiSetting().getMaxLoopCount()).thenReturn(3);
		when(author.isEntitledToAi(ai)).thenReturn(true);
		when(request.getSubmitter()).thenReturn(submitter);
		when(request.getMergeAssigneeAi()).thenReturn(ai);
		var watches = List.of(watch(submitter), watch(watcher), watch(ai), watch(formerReader));
		when(request.getWatches()).thenReturn(watches);
		when(users.findByName("bob")).thenReturn(submitter);
		when(users.findByName("guest")).thenReturn(guest);
		when(users.findByName("assistant")).thenReturn(ai);

		var thread = new CodeComment();
		thread.setProject(project);
		thread.setContent("First @assistant @guest");
		thread.setMark(Mark.of("hash", "a&b.java", new PlanarRange(1, 0, 4, 1)));
		var ident = thread.getMark().getBlobIdent();
		var source = "before\r\n  if (a < b) {\r\n    run();\r\n  }\r\n  omitted();";
		when(project.getBlob(ident, false)).thenReturn(new Blob(ident, ObjectId.zeroId(), source.getBytes(StandardCharsets.UTF_8)));
		var otherThread = new CodeComment();
		otherThread.setProject(project);
		otherThread.setMark(thread.getMark());
		var reply = new CodeCommentReply();
		reply.setComment(otherThread);
		reply.setContent("Last @bob @assistant");
		var change = new PullRequestChange();
		change.setData(approved ? new PullRequestApproveData() : new PullRequestRequestedForChangesData());
		var note = new PullRequestComment();
		note.setContent("Note @assistant");
		var drafts = List.of(new CodeCommentDraft(1L, null), new CodeCommentDraft(3L, 2L));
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
			when(comments.load(3L)).thenReturn(otherThread);
			when(replies.load(2L)).thenReturn(reply);
			when(urls.urlFor(thread, true)).thenReturn("https://example.org/thread");
			when(urls.urlFor(reply, true)).thenReturn("https://example.org/thread#reply");
			when(markdown.renderRawHtml(anyString())).thenAnswer(it -> it.getArgument(0));
			when(markdown.convertToExternal(anyString(), eq(project))).thenAnswer(it -> it.getArgument(0));
			app.when(() -> OneDev.getInstance(MailService.class)).thenReturn(mail);
			security.when(() -> SecurityUtils.canCreateWorkspaces(ai.asSubject(), project)).thenReturn(true);
			security.when(() -> SecurityUtils.canReadCode(submitter.asSubject(), project)).thenReturn(submitterCanRead);
			security.when(() -> SecurityUtils.canReadCode(watcher.asSubject(), project)).thenReturn(true);
			oem.when(OemUtils::getProductName).thenReturn("OneDev");
			var settings = mock(SettingService.class);
			var templates = new EmailTemplates();
			templates.setPullRequestNotification("${eventSummary}\n${eventBody}");
			when(settings.getEmailTemplates()).thenReturn(templates);
			app.when(() -> OneDev.getInstance(SettingService.class)).thenReturn(settings);

			verify(project, never()).getBlob(ident, false);

			manager.on(event);
			var body = event.getBody();
			var decision = approved ? "approved" : "requested changes";
			assertEquals(decision, event.getLastActivity().getDescription());
			var summary = "Alice " + decision + " and published 1 code comment and 1 reply\n";

			if (submitterCanRead) {
				verify(mail).sendMailAsync(argThat(to -> to.contains("bob@example.org")), any(), any(),
						eq("[PR #123] (" + title + " & Mentioned You) Fix login failure"),
						eq(escapeHtml5(summary) + body.html()), eq(summary + body.text()),
						any(), eq("Alice"), eq("<" + threadId + "-pr-uuid@onedev>"));
			}
			verify(mail).sendMailAsync(any(), any(), argThat(bcc -> bcc.contains("carol@example.org") && bcc.size() == 1),
					eq("[PR #123] (" + title + ") Fix login failure"),
					contains("if (a &lt; b)"), contains("2  if (a < b) {\n3    run();\n4  }\n   …"),
					eq("notifications+pullrequest~123@example.org"), any(), any());
			var renderer = mock(NotificationRenderer.class);
			event.renderBody(renderer);
			var order = inOrder(renderer);
			order.verify(renderer).comment(event.getCommentText());
			order.verify(renderer).file(startsWith("Comment on "), eq("https://example.org/thread"));
			order.verify(renderer).snippet(thread.getSnippet());
			order.verify(renderer).comment(event.draftTexts().get(0));
			order.verify(renderer).replyToCodeComment(1L);
			order.verify(renderer).file(startsWith("Reply on "), eq("https://example.org/thread#reply"));
			order.verify(renderer).snippet(otherThread.getSnippet());
			order.verify(renderer).comment(event.draftTexts().get(1));
			order.verify(renderer).replyToCodeComment(3L);
			verifyNoMoreInteractions(renderer);

			assertEquals(2, body.html().split("mailto:").length - 1);
			assertTrue(body.html().startsWith(note.getContent()));
			assertTrue(body.text().startsWith(note.getContent()));
			var text = body.text();
			assertTrue(text.indexOf(address) > text.indexOf(thread.getContent()));
			assertTrue(text.indexOf(address) < text.indexOf(reply.getContent()));
			assertTrue(text.indexOf(otherAddress) > text.indexOf(reply.getContent()));
			assertTrue(text.indexOf("run();") > 0);
			assertTrue(text.indexOf(thread.getContent()) > text.indexOf("run();"));
			assertTrue(text.lastIndexOf("run();") > text.indexOf(thread.getContent()));
			assertTrue(text.indexOf(reply.getContent()) > text.lastIndexOf("run();"));
			assertFalse(text.contains("omitted();"));
			assertEquals(2, body.html().split("<pre ").length - 1);
			verify(project, times(2)).getBlob(ident, false);
			verify(mail, times(submitterCanRead ? 2 : 1)).sendMailAsync(any(), any(), any(), any(), any(), any(), any(), any(), any());
			verify(workspaces).workOnPullRequest(eq(ai), eq(request), any(), any(), any(), any());
			verifyNoMoreInteractions(workspaces);
			assertTrue(body.html().contains("a&amp;b.java"));
			assertTrue(body.html().contains("thread#reply"));
		}
	}

	private User recipient(String address) {
		var user = mock(User.class, RETURNS_DEEP_STUBS);
		when(user.getName()).thenReturn(address.substring(0, address.indexOf('@')));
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
