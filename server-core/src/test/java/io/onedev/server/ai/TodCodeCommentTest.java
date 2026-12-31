package io.onedev.server.ai;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;

import jakarta.ws.rs.NotFoundException;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.subject.Subject;
import org.eclipse.jgit.lib.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.commons.loader.ImplementationRegistry;
import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.OneDev;
import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.git.BlobIdent;
import io.onedev.server.git.pullrequest.ComparisonBase;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.User;
import io.onedev.server.model.UserEntitlement;
import io.onedev.server.model.support.CompareContext;
import io.onedev.server.model.support.Mark;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.persistence.dao.Dao;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.CodeCommentService.PublishAction;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.CodeCommentDraft;
import io.onedev.server.util.diff.WhitespaceOption;
import io.onedev.server.util.jackson.ObjectMapperProvider;
import io.onedev.server.util.jackson.hibernate.HibernateObjectMapperModule;

class TodCodeCommentTest {

	private final TodResource resource = new TodResource();
	private final Project project = new Project();
	private final User user = new User();
	private final CodeComment comment = new CodeComment();
	private final CodeCommentService comments = mock(CodeCommentService.class);
	private final UrlService urls = mock(UrlService.class);

	@BeforeEach
	void setUp() throws Exception {
		FieldUtils.writeField(resource, "codeCommentService", comments, true);
		FieldUtils.writeField(resource, "urlService", urls, true);
		when(comments.get(7L)).thenReturn(comment);
		when(urls.urlFor(comment, true)).thenReturn("https://example.org/comment");
		project.setId(1L);
		project.setPath("team/app");
		user.setId(2L);
		user.setName("dev");
		comment.setId(7L);
		comment.setProject(project);
		comment.setUser(user);
	}

	@Test
	void anchorsCommentsToChangedAndUnchangedFilesAtTheSelectedUpdate() {
		var earlier = ObjectId.fromString("a".repeat(40));
		var head = ObjectId.fromString("b".repeat(40));
		var base = new ComparisonBase(ObjectId.fromString("c".repeat(40)), true);
		var earlierBase = new ComparisonBase(ObjectId.fromString("d".repeat(40)), true);
		var request = mock(PullRequest.class);
		var target = mock(Project.class);
		when(request.getProject()).thenReturn(target);
		when(request.getUpdates()).thenReturn(List.of(new PullRequestUpdate(), new PullRequestUpdate()));
		when(request.getUpdateComparison(0, 1)).thenReturn(
				new PullRequest.UpdateComparison(ObjectId.zeroId().name(), earlier.name(), earlierBase));
		when(request.getUpdateComparison(0, 2)).thenReturn(
				new PullRequest.UpdateComparison(ObjectId.zeroId().name(), head.name(), base));
		when(target.getChangedFiles(base.commit(), head)).thenReturn(List.of("app.java"));
		when(target.getChangedFiles(earlierBase.commit(), earlier)).thenReturn(List.of("other.java"));
		when(target.readLines(any(BlobIdent.class), eq(WhitespaceOption.DO_NOT_IGNORE), eq(false)))
				.thenReturn(java.util.Collections.nCopies(100, "same"));
		when(target.readLines(new BlobIdent(earlier.name(), "other.java"), WhitespaceOption.DO_NOT_IGNORE, false))
				.thenReturn(List.of("earlier"));
		when(target.readLines(new BlobIdent(head.name(), "missing.java"), WhitespaceOption.DO_NOT_IGNORE, false))
				.thenReturn(null);
		var post = new TodPost(Map.of("content", "Check this"), null);
		try (var app = mockStatic(OneDev.class)) {
			app.when(() -> OneDev.getInstance(CodeCommentService.class)).thenReturn(comments);
			var saved = PullRequestHelper.addCodeComment(request, user, null, "app.java", 50, 52, false, post);
			assertFalse(saved.isDraft());
			assertEquals(Mark.of(head.name(), "app.java", new PlanarRange(49, 0, 51, 4)), saved.getMark());
			assertEquals(ObjectId.zeroId(), saved.getCompareContext().getOldCommitId());
			assertEquals(head, saved.getCompareContext().getNewCommitId());
			var unchanged = PullRequestHelper.addCodeComment(request, user, null, "other.java", 50, 52, true, post);
			assertTrue(unchanged.isDraft());
			assertEquals(Mark.of(head.name(), "other.java", new PlanarRange(49, 0, 51, 4)), unchanged.getMark());
			assertSame(request, unchanged.getRequest());
			assertEquals(head, unchanged.getCompareContext().getOldCommitId());
			assertEquals(head, unchanged.getCompareContext().getNewCommitId());
			var pinned = PullRequestHelper.addCodeComment(request, user, 1, "other.java", 1, 1, true, post);
			assertEquals(Mark.of(earlier.name(), "other.java", new PlanarRange(0, 0, 0, 7)), pinned.getMark());
			assertEquals(ObjectId.zeroId(), pinned.getCompareContext().getOldCommitId());
			assertEquals(earlier, pinned.getCompareContext().getNewCommitId());
			assertThrows(io.onedev.server.exception.NotFoundException.class,
					() -> PullRequestHelper.addCodeComment(request, user, null, "missing.java", 50, 52, true, post));
			assertThrows(NotAcceptableException.class,
					() -> PullRequestHelper.addCodeComment(request, user, 1, "other.java", 1, 2, true, post));
			verify(comments).create(saved);
			verify(comments).create(unchanged);
			verify(comments).create(pinned);
		}
	}

	@Test
	void savesDraftRepliesOnlyOnVisiblePullRequestThreads() {
		var subject = mock(Subject.class);
		var post = new TodPost(Map.of("content", "Follow up"), null);
		var replies = mock(CodeCommentReplyService.class);
		try (var security = mockStatic(SecurityUtils.class); var app = mockStatic(OneDev.class)) {
			security.when(() -> SecurityUtils.getUser(subject)).thenReturn(user);
			security.when(() -> SecurityUtils.canReadCode(subject, project)).thenReturn(true);
			app.when(() -> OneDev.getInstance(CodeCommentReplyService.class)).thenReturn(replies);
			app.when(() -> OneDev.getInstance(UrlService.class)).thenReturn(urls);
			assertThrows(jakarta.ws.rs.NotAcceptableException.class,
					() -> CodeCommentHelper.addReply(subject, comment, true, post));
			comment.setRequest(new PullRequest());
			comment.setDraft(true);
			comment.setUser(new User());
			assertThrows(UnauthorizedException.class, () -> CodeCommentHelper.addReply(subject, comment, true, post));
			verifyNoInteractions(replies);
			comment.setDraft(false);
			doAnswer(it -> {
				it.getArgument(0, CodeCommentReply.class).setId(8L);
				return null;
			}).when(replies).create(any(CodeCommentReply.class));
			when(urls.urlFor(any(CodeCommentReply.class), eq(true))).thenReturn("https://example.org/reply");
			assertEquals(8L, CodeCommentHelper.addReply(subject, comment, true, post).get("id"));
			verify(replies).create(argThat(reply -> reply.isDraft() && reply.getUser() == user
					&& reply.getComment() == comment && reply.getContent().equals("Follow up")));
		}
	}

	@Test
	void listsOwnDraftsAndPublishesTheSelectionInOrder() throws Exception {
		var subject = mock(Subject.class);
		var request = new PullRequest();
		request.setId(3L);
		request.setNumber(42L);
		request.setTargetProject(project);
		var update = new PullRequestUpdate();
		update.setId(4L);
		request.getUpdates().add(update);
		var projects = mock(ProjectService.class);
		when(projects.findByPath("team/app")).thenReturn(project);
		when(projects.load(1L)).thenReturn(project);
		var requests = mock(PullRequestService.class);
		when(requests.find(project, 42L)).thenReturn(request);
		when(urls.urlFor(request, true)).thenReturn("https://example.org/pr");
		var transactions = mock(TransactionService.class);
		when(transactions.call(any())).thenAnswer(it -> it.getArgument(0, Callable.class).call());
		FieldUtils.writeField(resource, "pullRequestService", requests, true);
		FieldUtils.writeField(resource, "transactionService", transactions, true);
		var ref = "team/app#42";
		var drafts = List.of(new CodeCommentDraft(7L, null), new CodeCommentDraft(7L, 8L));
		comment.setDraft(true);
		comment.setContent("Finding");
		comment.setMark(Mark.of("a".repeat(40), "app.java", new PlanarRange(0, 0, 1, 2)));
		when(comments.load(7L)).thenReturn(comment);
		var replies = mock(CodeCommentReplyService.class);
		var reply = new CodeCommentReply();
		reply.setContent("Follow up");
		when(replies.load(8L)).thenReturn(reply);
		try (var security = mockStatic(SecurityUtils.class); var app = mockStatic(OneDev.class)) {
			app.when(() -> OneDev.getInstance(ProjectService.class)).thenReturn(projects);
			app.when(() -> OneDev.getInstance(UrlService.class)).thenReturn(urls);
			app.when(() -> OneDev.getInstance(CodeCommentService.class)).thenReturn(comments);
			app.when(() -> OneDev.getInstance(CodeCommentReplyService.class)).thenReturn(replies);
			security.when(SecurityUtils::getSubject).thenReturn(subject);
			security.when(SecurityUtils::getUser).thenReturn(user);
			security.when(() -> SecurityUtils.getUser(subject)).thenReturn(user);
			security.when(() -> SecurityUtils.canReadCode(project)).thenReturn(true);
			assertThrows(jakarta.ws.rs.NotAcceptableException.class, () ->
					resource.publishPullRequestDrafts(ref, null, PublishAction.PUBLISH, Set.of(), Set.of(), null));
			when(comments.queryDrafts(user, request)).thenReturn(drafts);
			var listed = resource.getPullRequestDrafts(ref);
			assertEquals("Finding", listed.get(0).get("content"));
			assertFalse(listed.get(0).containsKey("replyId"));
			assertEquals(7L, listed.get(1).get("commentId"));
			assertEquals(8L, listed.get(1).get("replyId"));
			assertEquals("Follow up", listed.get(1).get("content"));
			assertThrows(jakarta.ws.rs.NotAcceptableException.class, () ->
					resource.publishPullRequestDrafts(ref, 1, PublishAction.APPROVE, Set.of(7L, 9L), Set.of(), null));
			assertThrows(jakarta.ws.rs.NotAcceptableException.class, () ->
					resource.publishPullRequestDrafts(ref, null, PublishAction.PUBLISH, Set.of(), Set.of(8L), null));
			assertThrows(jakarta.ws.rs.NotAcceptableException.class, () ->
					resource.publishPullRequestDrafts(ref, null, PublishAction.APPROVE, Set.of(), Set.of(), null));
			verify(comments, never()).publishDrafts(any(), any(), any(), any(), any());
			resource.publishPullRequestDrafts(ref, null, PublishAction.PUBLISH, Set.of(), Set.of(), null);
			verify(comments).publishDrafts(user, update, drafts, PublishAction.PUBLISH, null);
			var summary = new TodPost(Map.of("content", "  Review\n"), null);
			resource.publishPullRequestDrafts(ref, 1, PublishAction.REQUEST_CHANGES, Set.of(7L), Set.of(), summary);
			verify(comments).publishDrafts(user, update, List.of(drafts.get(0)), PublishAction.REQUEST_CHANGES, "  Review\n");
			comment.setDraft(false);
			when(comments.queryDrafts(user, request)).thenReturn(List.of(drafts.get(1)));
			resource.publishPullRequestDrafts(ref, 1, PublishAction.APPROVE, Set.of(), Set.of(8L), null);
			verify(comments).publishDrafts(user, update, List.of(drafts.get(1)), PublishAction.APPROVE, null);
			security.verify(() -> SecurityUtils.checkWorkOnProject(subject, project), times(3));
		}
	}

	@Test
	void requiresLoginPublishedThreadAndCodeAccess() {
		try (var security = mockStatic(SecurityUtils.class)) {
			assertThrows(UnauthenticatedException.class, () -> resource.getCodeComment(7L));
			security.when(SecurityUtils::getUser).thenReturn(user);
			assertThrows(UnauthorizedException.class, () -> resource.getCodeComment(7L));
			security.when(() -> SecurityUtils.canReadCode(project)).thenReturn(true);
			comment.setDraft(true);
			assertThrows(NotFoundException.class, () -> resource.getCodeComment(7L));
			assertThrows(NotFoundException.class, () -> resource.getCodeComment(8L));
		}
	}

	@Test
	void returnsOriginalRevisionAndOnlyPublishedReplies() {
		var context = new CompareContext();
		context.setOldCommitHash("a".repeat(40));
		context.setNewCommitHash("b".repeat(40));
		comment.setCompareContext(context);
		comment.setMark(Mark.of(context.getOldCommitHash(), "app.java", new PlanarRange(3, 0, 5, 7)));
		comment.setContent("Check the old side");
		var published = new CodeCommentReply();
		published.setUser(user);
		published.setContent("Published reply");
		published.setId(9L);
		var draft = new CodeCommentReply();
		draft.setUser(user);
		draft.setDraft(true);
		draft.setContent("Private draft");
		comment.getReplies().addAll(List.of(published, draft));

		try (var security = mockStatic(SecurityUtils.class); var app = mockStatic(OneDev.class)) {
			security.when(SecurityUtils::getUser).thenReturn(user);
			security.when(() -> SecurityUtils.canReadCode(project)).thenReturn(true);
			var mapper = new ObjectMapperProvider(Set.of(), Set.of(), mock(ImplementationRegistry.class),
					Set.of(it -> it.registerModule(new HibernateObjectMapperModule(mock(Dao.class))))).get();
			app.when(() -> OneDev.getInstance(ObjectMapper.class)).thenReturn(mapper);
			var data = resource.getCodeComment(7L);
			assertEquals("team/app", data.get("project"));
			assertEquals("dev", data.get("user"));
			assertFalse(data.containsKey("authorEntitledToAi"));
			assertEquals("Check the old side", data.get("content"));
			assertEquals("https://example.org/comment", data.get("link"));
			assertFalse(data.containsKey("oldCommitHash"));
			assertFalse(data.containsKey("newCommitHash"));
			assertFalse(data.containsKey("whitespaceOption"));
			assertFalse(data.containsKey("workspaces"));
			assertFalse(data.containsKey("pullRequest"));
			assertEquals(List.of(Map.of("id", 9L, "user", "dev", "content", "Published reply",
					"date", published.getDate())), data.get("replies"));

			var ai = new User();
			ai.setType(User.Type.AI);
			ai.setId(3L);
			security.when(SecurityUtils::getUser).thenReturn(ai);
			var entitlement = new UserEntitlement();
			entitlement.setAI(ai);
			user.getAiEntitlements().add(entitlement);
			var other = new User();
			other.setId(4L);
			published.setUser(other);

			var request = new PullRequest();
			request.setTargetProject(project);
			var update = new PullRequestUpdate();
			update.setHeadCommitHash(context.getNewCommitHash());
			request.getUpdates().add(update);
			request.getCodeComments().add(comment);
			for (var thread : List.of(resource.getCodeComment(7L), PullRequestHelper.getCodeComments(request, ai).get(0))) {
				assertEquals(context.getOldCommitHash(), thread.get("commitHash"));
				assertEquals("app.java", thread.get("filePath"));
				assertEquals(4, thread.get("fromLineNumber"));
				assertEquals(6, thread.get("toLineNumber"));
				assertEquals(true, thread.get("authorEntitledToAi"));
				var replies = (List<?>) thread.get("replies");
				assertEquals(1, replies.size());
				assertEquals(false, ((Map<?, ?>) replies.get(0)).get("authorEntitledToAi"));
			}
		}
	}
}
