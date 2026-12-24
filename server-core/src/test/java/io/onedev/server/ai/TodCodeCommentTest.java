package io.onedev.server.ai;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.ws.rs.NotFoundException;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.eclipse.jgit.lib.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.commons.loader.ImplementationRegistry;
import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.OneDev;
import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.git.BlobIdent;
import io.onedev.server.git.ComparisonBase;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.User;
import io.onedev.server.model.UserEntitlement;
import io.onedev.server.model.support.CompareContext;
import io.onedev.server.model.support.Mark;
import io.onedev.server.persistence.dao.Dao;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.diff.WhitespaceOption;
import io.onedev.server.util.jackson.ObjectMapperProvider;
import io.onedev.server.util.jackson.hibernate.HibernateObjectMapperModule;

class TodCodeCommentTest {

	private final TodResource resource = new TodResource();
	private final Project project = new Project();
	private final User user = new User();
	private final CodeComment comment = new CodeComment();

	@BeforeEach
	void setUp() throws Exception {
		var comments = mock(CodeCommentService.class);
		var urls = mock(UrlService.class);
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
	void allowsReviewCommentsOnChangedAndUnchangedFilesAtHead() {
		var base = ObjectId.fromString("a".repeat(40));
		var head = ObjectId.fromString("b".repeat(40));
		var request = mock(PullRequest.class);
		var update = mock(PullRequestUpdate.class);
		var target = mock(Project.class);
		when(request.getProject()).thenReturn(target);
		when(request.getComparisonBase()).thenReturn(new ComparisonBase(base, true));
		when(request.getLatestUpdate()).thenReturn(update);
		when(update.getHeadCommitId()).thenReturn(head);
		when(request.getChangedFiles()).thenReturn(List.of("app.java"));
		when(target.readLines(any(BlobIdent.class), eq(WhitespaceOption.DO_NOT_IGNORE), eq(false)))
				.thenReturn(java.util.Collections.nCopies(100, "same"));
		when(target.readLines(new BlobIdent(head.name(), "missing.java"), WhitespaceOption.DO_NOT_IGNORE, false))
				.thenReturn(null);
		var post = new TodPost(Map.of("content", "Check this"), null);
		var comments = mock(CodeCommentService.class);
		try (var app = mockStatic(OneDev.class)) {
			app.when(() -> OneDev.getInstance(CodeCommentService.class)).thenReturn(comments);
			var saved = PullRequestHelper.addCodeComment(request, user, "app.java", 50, 52, post);
			assertEquals(Mark.of(head.name(), "app.java", new PlanarRange(49, 0, 51, 4)), saved.getMark());
			assertEquals(base, saved.getCompareContext().getOldCommitId());
			assertEquals(head, saved.getCompareContext().getNewCommitId());
			var unchanged = PullRequestHelper.addCodeComment(request, user, "other.java", 50, 52, post);
			assertEquals(Mark.of(head.name(), "other.java", new PlanarRange(49, 0, 51, 4)), unchanged.getMark());
			assertSame(request, unchanged.getCompareContext().getPullRequest());
			assertEquals(head, unchanged.getCompareContext().getOldCommitId());
			assertEquals(head, unchanged.getCompareContext().getNewCommitId());
			assertThrows(io.onedev.server.exception.NotFoundException.class,
					() -> PullRequestHelper.addCodeComment(request, user, "missing.java", 50, 52, post));
			assertThrows(NotAcceptableException.class,
					() -> PullRequestHelper.addCodeComment(request, user, "other.java", 50, 101, post));
			verify(comments).create(saved);
			verify(comments).create(unchanged);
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
