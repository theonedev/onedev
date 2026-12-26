package io.onedev.server.rest.resource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import jakarta.ws.rs.NotAcceptableException;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.subject.Subject;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

import io.onedev.commons.loader.ImplementationRegistry;
import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.data.migration.VersionedXmlDoc;
import io.onedev.server.git.Blob;
import io.onedev.server.git.BlobIdent;
import io.onedev.server.git.ComparisonBase;
import io.onedev.server.git.service.GitService;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.model.support.CompareContext;
import io.onedev.server.model.support.Mark;
import io.onedev.server.rest.resource.CodeCommentResource.CodeCommentCreateData;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.AuditService;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.rest.resource.support.MarkData;
import io.onedev.server.rest.resource.support.CompareContextData;
import io.onedev.server.rest.resource.support.PlanarRangeData;
import io.onedev.server.util.jackson.ObjectMapperProvider;
import io.onedev.server.util.diff.WhitespaceOption;
import io.onedev.server.validation.HibernateValidationTestSupport;

class CodeCommentResourceTest extends HibernateValidationTestSupport {

	private static final String COMMIT = "1234567890123456789012345678901234567890";
	private static final ObjectId COMMIT_ID = ObjectId.fromString(COMMIT);

	private CodeCommentService comments;
	private AuditService audit;
	private ProjectService projects;
	private PullRequestService pullRequests;
	private GitService gitService;
	private CodeCommentResource resource;
	private Project project;
	private User user;
	private Subject subject;
	private MockedStatic<SecurityUtils> security;
	private MockedStatic<VersionedXmlDoc> xml;

	@BeforeEach
	void setUp() throws IllegalAccessException {
		comments = mock(CodeCommentService.class);
		audit = mock(AuditService.class);
		projects = mock(ProjectService.class);
		pullRequests = mock(PullRequestService.class);
		gitService = mock(GitService.class);
		resource = new CodeCommentResource();
		FieldUtils.writeField(resource, "commentService", comments, true);
		FieldUtils.writeField(resource, "auditService", audit, true);
		FieldUtils.writeField(resource, "projectService", projects, true);
		FieldUtils.writeField(resource, "pullRequestService", pullRequests, true);
		FieldUtils.writeField(resource, "gitService", gitService, true);
		project = mock(Project.class);
		user = new User();
		user.setId(2L);
		when(projects.load(1L)).thenReturn(project);
		when(gitService.hasObjects(project, COMMIT_ID)).thenReturn(true);
		var blob = mock(Blob.class);
		when(blob.getText()).thenReturn(new Blob.Text(StandardCharsets.UTF_8, "hello\nworld"));
		when(project.getBlob(any(BlobIdent.class), eq(false))).thenReturn(blob);
		security = mockStatic(SecurityUtils.class);
		subject = mock(Subject.class);
		security.when(SecurityUtils::getSubject).thenReturn(subject);
		security.when(() -> SecurityUtils.getUser(subject)).thenReturn(user);
		security.when(SecurityUtils::getUser).thenReturn(user);
		security.when(SecurityUtils::getAuthUser).thenReturn(user);
		security.when(() -> SecurityUtils.canReadCode(project)).thenReturn(true);
		security.when(() -> SecurityUtils.canReadCode(subject, project))
				.thenAnswer(invocation -> SecurityUtils.canReadCode(project));
		xml = mockStatic(VersionedXmlDoc.class);
		var document = mock(VersionedXmlDoc.class);
		when(document.toXML()).thenReturn("<comment/>");
		xml.when(() -> VersionedXmlDoc.fromBean(any())).thenReturn(document);
	}

	@AfterEach
	void tearDown() {
		if (xml != null)
			xml.close();
		if (security != null)
			security.close();
	}

	@Test
	void mapsCommentRangeLikePullRequestUiWithoutChangingOriginalMark() {
		var comment = existingComment();
		comment.setMark(Mark.of(COMMIT, "file.txt", new PlanarRange(0, 1, 2, 3)));
		var originalMark = comment.getMark();
		var targetCommit = "abcdefabcdefabcdefabcdefabcdefabcdefabcd";
		when(project.readLines(any(BlobIdent.class), any(WhitespaceOption.class), anyBoolean())).thenCallRealMethod();
		var oldBlob = mock(Blob.class);
		when(oldBlob.getText()).thenReturn(new Blob.Text(StandardCharsets.UTF_8, "first  \nmiddle\nlast"));
		when(project.getBlob(new BlobIdent(COMMIT, "file.txt", FileMode.REGULAR_FILE.getBits()), true)).thenReturn(oldBlob);
		var newBlob = mock(Blob.class);
		when(newBlob.getText()).thenReturn(new Blob.Text(StandardCharsets.UTF_8, "inserted\nfirst\nmiddle \nlast"));
		when(project.getBlob(new BlobIdent(targetCommit, "file.txt", FileMode.REGULAR_FILE.getBits()), false)).thenReturn(newBlob);

		assertEquals(Mark.of(targetCommit, "file.txt", new PlanarRange(1, 1, 3, 3)), resource.getMark(4L, targetCommit));
		assertSame(originalMark, comment.getMark());

		// The UI rejects a range with a changed interior line even if both endpoints still match.
		when(newBlob.getText()).thenReturn(new Blob.Text(StandardCharsets.UTF_8, "inserted\nfirst\nchanged\nlast"));
		assertNull(resource.getMark(4L, targetCommit));
		when(newBlob.getText()).thenReturn(null);
		assertNull(resource.getMark(4L, targetCommit));
		when(project.getBlob(new BlobIdent(targetCommit, "file.txt", FileMode.REGULAR_FILE.getBits()), false)).thenReturn(null);
		assertNull(resource.getMark(4L, targetCommit));
		verifyNoInteractions(audit);
	}

	@Test
	void returnsOriginalMarkWithoutTargetCommitAndChecksPermission() throws Exception {
		var comment = existingComment();
		var method = CodeCommentResource.class.getMethod("getMark", Long.class, String.class);
		assertTrue(validator.forExecutables().validateParameters(resource, method, new Object[] {4L, null}).isEmpty());
		assertSame(comment.getMark(), resource.getMark(4L, null));
		security.when(() -> SecurityUtils.canReadCode(project)).thenReturn(false);
		assertThrows(UnauthorizedException.class, () -> resource.getMark(4L, COMMIT));
		verify(project, never()).readLines(any(), any(), anyBoolean());
	}

	@Test
	void listsOnlyRepliesOfTheRequestedCommentWithCodeReadPermission() {
		var comment = existingComment();
		assertTrue(resource.getReplies(4L).isEmpty());
		var reply = new CodeCommentReply();
		reply.setComment(comment);
		comment.getReplies().add(reply);
		assertEquals(List.of(reply), resource.getReplies(4L));
		security.when(() -> SecurityUtils.canReadCode(project)).thenReturn(false);
		assertThrows(UnauthorizedException.class, () -> resource.getReplies(4L));
	}

	@Test
	void directCommentAccessRequiresCodeReadPermissionAndFiltersDraftReplies() {
		var comment = existingComment();
		comment.setDraft(true);
		var reply = new CodeCommentReply();
		reply.setComment(comment);
		reply.setUser(user);
		reply.setDraft(true);
		comment.getReplies().add(reply);

		assertSame(comment, resource.getComment(4L));
		assertTrue(resource.getReplies(4L).isEmpty());
		security.when(SecurityUtils::getUser).thenReturn(new User());
		assertSame(comment, resource.getComment(4L));
		assertTrue(resource.getReplies(4L).isEmpty());
		comment.setDraft(false);
		reply.setDraft(false);
		assertEquals(List.of(reply), resource.getReplies(4L));
		security.when(() -> SecurityUtils.canReadCode(project)).thenReturn(false);
		assertThrows(UnauthorizedException.class, () -> resource.getComment(4L));
	}

	@Test
	void requiresPullRequestForDraftComment() {
		var data = createData();
		data.setDraft(true);
		assertThrows(NotAcceptableException.class, () -> resource.createComment(data));
		verifyNoInteractions(comments);
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void acceptsAnyInBoundsRangeOnEitherSideOfAChangedFile(boolean leftSide) {
		var head = ObjectId.fromString("a".repeat(40));
		when(gitService.hasObjects(project, head)).thenReturn(true);
		when(project.getChangedFiles(COMMIT_ID, head)).thenReturn(List.of("file.txt"));
		var file = mock(Blob.class);
		when(file.getText()).thenReturn(new Blob.Text(StandardCharsets.UTF_8, "same\n".repeat(100)));
		when(project.getBlob(any(BlobIdent.class), eq(false))).thenReturn(file);
		var data = createData();
		data.getCompareContext().setNewCommitHash(head.name());
		var markedCommit = leftSide ? COMMIT : head.name();
		data.getMark().setCommitHash(markedCommit);
		data.getMark().setRange(rangeData(49, 0, 51, 4));
		doAnswer(invocation -> {
			CodeComment comment = invocation.getArgument(0);
			assertFalse(comment.isDraft());
			assertEquals(COMMIT_ID, comment.getCompareContext().getOldCommitId());
			assertEquals(head, comment.getCompareContext().getNewCommitId());
			assertEquals(markedCommit, comment.getMark().getCommitHash());
			assertEquals(new PlanarRange(49, 0, 51, 4), comment.getMark().getRange());
			comment.setId(4L);
			return null;
		}).when(comments).create(any());

		assertEquals(4L, resource.createComment(data));
		verify(comments).create(any());
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void storesZeroForThePullRequestBaseButMarksTheDisplayedCommit(boolean leftSide) {
		var head = ObjectId.fromString("a".repeat(40));
		var zero = ObjectId.zeroId().name();
		var request = mock(PullRequest.class);
		when(pullRequests.load(3L)).thenReturn(request);
		when(request.getProject()).thenReturn(project);
		when(request.getUpdateComparison(zero, head.name())).thenReturn(
				new PullRequest.UpdateComparison(zero, head.name(), new ComparisonBase(COMMIT_ID, true)));
		when(gitService.hasObjects(project, head)).thenReturn(true);
		when(project.getChangedFiles(COMMIT_ID, head)).thenReturn(List.of("file.txt"));
		var data = createData();
		data.getCompareContext().setPullRequestId(3L);
		data.getCompareContext().setOldCommitHash(zero);
		data.getCompareContext().setNewCommitHash(head.name());
		data.getMark().setCommitHash(zero);
		assertThrows(NotAcceptableException.class, () -> resource.createComment(data));
		var markedCommit = leftSide ? COMMIT : head.name();
		data.getMark().setCommitHash(markedCommit);
		doAnswer(invocation -> {
			CodeComment comment = invocation.getArgument(0);
			assertEquals(zero, comment.getCompareContext().getOldCommitHash());
			assertEquals(markedCommit, comment.getMark().getCommitHash());
			comment.setId(4L);
			return null;
		}).when(comments).create(any());
		assertEquals(4L, resource.createComment(data));

		// The displayed base is valid on the diff, but is not an update head for file comments.
		data.getCompareContext().setOldCommitHash(COMMIT);
		data.getCompareContext().setNewCommitHash(COMMIT);
		data.getMark().setCommitHash(COMMIT);
		assertThrows(NotAcceptableException.class, () -> resource.createComment(data));
		verify(comments).create(any());
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void requiresSingleRevisionForUnchangedFiles(boolean leftSide) {
		var head = ObjectId.fromString("a".repeat(40));
		var request = mock(PullRequest.class);
		when(pullRequests.load(3L)).thenReturn(request);
		when(request.getProject()).thenReturn(project);
		when(request.getUpdateComparison(COMMIT, head.name())).thenReturn(
				new PullRequest.UpdateComparison(COMMIT, head.name(), new ComparisonBase(COMMIT_ID, true)));
		when(gitService.hasObjects(project, head)).thenReturn(true);
		when(project.getChangedFiles(COMMIT_ID, head)).thenReturn(List.of("other.txt"));
		var data = createData();
		data.getCompareContext().setPullRequestId(3L);
		data.getCompareContext().setNewCommitHash(head.name());
		var markedCommit = leftSide ? COMMIT : head.name();
		data.getMark().setCommitHash(markedCommit);
		assertThrows(NotAcceptableException.class, () -> resource.createComment(data));
		verifyNoInteractions(comments);

		data.getCompareContext().setOldCommitHash(markedCommit);
		data.getCompareContext().setNewCommitHash(markedCommit);
		when(request.getUpdateNumber(markedCommit)).thenReturn(leftSide ? 1 : 2);
		data.getMark().setCommitHash(leftSide ? head.name() : COMMIT);
		assertThrows(NotAcceptableException.class, () -> resource.createComment(data));
		data.getMark().setCommitHash(markedCommit);
		doAnswer(invocation -> {
			CodeComment comment = invocation.getArgument(0);
			assertSame(request, comment.getCompareContext().getPullRequest());
			assertEquals(markedCommit, comment.getCompareContext().getOldCommitHash());
			assertEquals(markedCommit, comment.getCompareContext().getNewCommitHash());
			assertEquals(markedCommit, comment.getMark().getCommitHash());
			comment.setId(4L);
			return null;
		}).when(comments).create(any());

		assertEquals(4L, resource.createComment(data));
		when(project.getBlob(new BlobIdent(markedCommit, "file.txt"), false)).thenReturn(null);
		assertThrows(NotAcceptableException.class, () -> resource.createComment(data));
		verify(comments).create(any());
	}

	@Test
	void validatesTheDisplayedUpdateDiffButStoresThePreviousHead() {
		var head = ObjectId.fromString("a".repeat(40));
		var synthetic = ObjectId.fromString("b".repeat(40));
		var request = mock(PullRequest.class);
		when(pullRequests.load(3L)).thenReturn(request);
		when(request.getProject()).thenReturn(project);
		when(request.getUpdateComparison(COMMIT, head.name())).thenReturn(
				new PullRequest.UpdateComparison(COMMIT, head.name(), new ComparisonBase(synthetic, true, true)));
		when(gitService.hasObjects(project, head)).thenReturn(true);
		when(project.getChangedFiles(synthetic, head)).thenReturn(List.of("file.txt"));
		var data = createData();
		data.getCompareContext().setPullRequestId(3L);
		data.getCompareContext().setNewCommitHash(head.name());
		assertThrows(NotAcceptableException.class, () -> resource.createComment(data));
		data.getMark().setCommitHash(head.name());
		doAnswer(invocation -> {
			CodeComment comment = invocation.getArgument(0);
			assertEquals(COMMIT, comment.getCompareContext().getOldCommitHash());
			assertEquals(head, comment.getMark().getCommitId());
			comment.setId(4L);
			return null;
		}).when(comments).create(any());
		assertEquals(4L, resource.createComment(data));
		verify(project, never()).getChangedFiles(COMMIT_ID, head);
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void createsCommentFromJsonWithPullRequestContext(boolean scopedToken) throws Exception {
		if (scopedToken)
			security.when(SecurityUtils::getAuthUser).thenReturn(null);
		var request = mock(PullRequest.class);
		when(request.getProject()).thenReturn(project);
		when(request.getUpdateNumber(COMMIT)).thenReturn(1);
		when(pullRequests.load(3L)).thenReturn(request);
		var mapper = new ObjectMapperProvider(Set.of(), Set.of(), mock(ImplementationRegistry.class), Set.of()).get();
		var data = mapper.readValue("{\"projectId\":1,\"content\":\"Review this\",\"draft\":true,"
				+ "\"mark\":{\"commitHash\":\"" + COMMIT + "\",\"path\":\"file.txt\","
				+ "\"range\":{\"fromRow\":0,\"fromColumn\":0,\"toRow\":0,\"toColumn\":5}},"
				+ "\"compareContext\":{\"oldCommitHash\":\"" + COMMIT + "\",\"newCommitHash\":\"" + COMMIT
				+ "\",\"pullRequestId\":3}}", CodeCommentCreateData.class);
		assertTrue(validator.validate(data).isEmpty());
		var range = new PlanarRange(0, 0, 1, 4, 4);
		assertEquals(range, mapper.readValue(mapper.writeValueAsString(range), PlanarRangeData.class).toPlanarRange());
		doAnswer(invocation -> {
			CodeComment comment = invocation.getArgument(0);
			assertSame(project, comment.getProject());
			assertSame(user, comment.getUser());
			assertSame(request, comment.getCompareContext().getPullRequest());
			assertEquals(WhitespaceOption.IGNORE_TRAILING, comment.getCompareContext().getWhitespaceOption());
			assertEquals(new PlanarRange(0, 0, 0, 5), comment.getMark().getRange());
			assertEquals("Review this", comment.getContent());
			assertTrue(comment.isDraft());
			comment.setId(4L);
			return null;
		}).when(comments).create(any());
		assertEquals(4L, resource.createComment(data));
		verifyNoInteractions(audit);
	}

	@Test
	void requiresAuthenticationAndCodeReadPermissionToCreate() {
		security.when(SecurityUtils::getUser).thenReturn(null);
		assertThrows(UnauthenticatedException.class, () -> resource.createComment(createData()));
		verifyNoInteractions(projects, comments);
		security.when(SecurityUtils::getUser).thenReturn(user);
		security.when(SecurityUtils::getAuthUser).thenReturn(null);
		security.when(() -> SecurityUtils.canReadCode(project)).thenReturn(false);
		assertThrows(UnauthorizedException.class, () -> resource.createComment(createData()));
		verifyNoInteractions(comments, audit);
	}

	@Test
	void rejectsCrossProjectPullRequestAndInvalidLocations() {
		var data = createData();
		var request = new PullRequest();
		request.setTargetProject(new Project());
		when(pullRequests.load(3L)).thenReturn(request);
		data.getCompareContext().setPullRequestId(3L);
		assertThrows(NotAcceptableException.class, () -> resource.createComment(data));
		data.getCompareContext().setPullRequestId(null);
		data.getMark().setCommitHash("invalid");
		assertThrows(NotAcceptableException.class, () -> resource.createComment(data));
		data.getMark().setCommitHash(COMMIT);
		data.getMark().setRange(rangeData(0, 0, 2, 0));
		assertThrows(NotAcceptableException.class, () -> resource.createComment(data));
		data.getMark().setRange(rangeData(0, 0, 0, 5));
		when(gitService.hasObjects(project, COMMIT_ID)).thenReturn(false);
		assertThrows(NotAcceptableException.class, () -> resource.createComment(data));
		verifyNoInteractions(comments, audit);
	}

	@Test
	void updatesOnlyContentAndSkipsUnchangedContent() {
		var comment = existingComment();
		security.when(() -> SecurityUtils.canModifyOrDelete(comment)).thenReturn(true);
		var mark = comment.getMark();
		var context = comment.getCompareContext();
		try (var response = resource.updateComment(4L, "Updated")) {
			assertEquals(200, response.getStatus());
		}
		assertEquals("Updated", comment.getContent());
		assertSame(user, comment.getUser());
		assertSame(mark, comment.getMark());
		assertSame(context, comment.getCompareContext());
		try (var response = resource.updateComment(4L, "Updated")) {
			assertEquals(200, response.getStatus());
		}
		verify(comments, times(1)).update(comment);
		verifyNoInteractions(audit);
	}

	@Test
	void auditsDeletionOfCodeCommentThread() {
		var comment = existingComment();
		security.when(() -> SecurityUtils.canModifyOrDelete(comment)).thenReturn(true);
		try (var response = resource.deleteComment(4L)) {
			assertEquals(200, response.getStatus());
		}
		verify(comments).delete(comment);
		verify(audit).audit(project, "deleted code comment on file \"file.txt\" via RESTful API", "<comment/>", null);
	}

	@Test
	void rejectsEditingWithoutPermission() {
		var comment = existingComment();
		assertThrows(UnauthorizedException.class, () -> resource.updateComment(4L, "Updated"));
		security.when(() -> SecurityUtils.canModifyOrDelete(comment)).thenReturn(true);
		security.when(() -> SecurityUtils.canReadCode(project)).thenReturn(false);
		assertThrows(UnauthorizedException.class, () -> resource.updateComment(4L, "Updated"));
		assertEquals("Original", comment.getContent());
		verify(comments, never()).update(any());
		verifyNoInteractions(audit);
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void changesStatus(boolean resolved) {
		var comment = existingComment();
		comment.setResolved(!resolved);
		security.when(() -> SecurityUtils.canChangeStatus(subject, comment)).thenReturn(true);
		try (var response = resolved ? resource.resolveComment(4L) : resource.unresolveComment(4L)) {
			assertEquals(200, response.getStatus());
		}
		verify(comments).changeStatus(comment, user, resolved);
		verify(comments, never()).update(any());
		verifyNoInteractions(audit);
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void rejectsStatusChangesAfterCodeReadAccessIsRevoked(boolean resolved) {
		var comment = existingComment();
		comment.setResolved(resolved);
		security.when(() -> SecurityUtils.canChangeStatus(subject, comment)).thenReturn(true);
		security.when(() -> SecurityUtils.canReadCode(project)).thenReturn(false);
		assertThrows(UnauthorizedException.class, () -> resource.resolveComment(4L));
		assertThrows(UnauthorizedException.class, () -> resource.unresolveComment(4L));
		assertEquals(resolved, comment.isResolved());
		verify(comments, never()).changeStatus(any(CodeComment.class), any(), anyBoolean());
		verifyNoInteractions(audit);
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void checksStatusPermissionEvenWhenAlreadyInRequestedState(boolean resolved) {
		var comment = existingComment();
		comment.setResolved(resolved);
		assertThrows(UnauthorizedException.class, () -> {
			if (resolved)
				resource.resolveComment(4L);
			else
				resource.unresolveComment(4L);
		});
		security.when(() -> SecurityUtils.canChangeStatus(subject, comment)).thenReturn(true);
		try (var response = resolved ? resource.resolveComment(4L) : resource.unresolveComment(4L)) {
			assertEquals(200, response.getStatus());
		}
		verify(comments).changeStatus(comment, user, resolved);
	}

	@Test
	void validatesRequiredFieldsAndContentLength() throws Exception {
		assertPaths(validator.validate(new CodeCommentCreateData()), "projectId", "content", "mark", "compareContext");
		var data = createData();
		data.setMark(new MarkData());
		data.setCompareContext(new CompareContextData());
		assertPaths(validator.validate(data), "mark.commitHash", "mark.path", "mark.range",
				"compareContext.oldCommitHash", "compareContext.newCommitHash");
		data = createData();
		data.getMark().setRange(new PlanarRangeData());
		assertTrue(validator.validate(data).isEmpty());
		var method = CodeCommentResource.class.getMethod("updateComment", Long.class, String.class);
		for (String content : new String[] {null, " ", "x".repeat(CodeComment.MAX_CONTENT_LEN + 1)}) {
			assertFalse(validator.forExecutables().validateParameters(resource, method,
					new Object[] {4L, content}).isEmpty());
		}
		assertTrue(validator.forExecutables().validateParameters(resource, method,
				new Object[] {4L, "Updated"}).isEmpty());
	}

	private PlanarRangeData rangeData(int fromRow, int fromColumn, int toRow, int toColumn) {
		var range = new PlanarRangeData();
		range.setFromRow(fromRow);
		range.setFromColumn(fromColumn);
		range.setToRow(toRow);
		range.setToColumn(toColumn);
		return range;
	}

	private CodeCommentCreateData createData() {
		var data = new CodeCommentCreateData();
		data.setProjectId(1L);
		data.setContent("Original");
		var mark = new MarkData();
		mark.setCommitHash(COMMIT);
		mark.setPath("file.txt");
		mark.setRange(rangeData(0, 0, 0, 5));
		data.setMark(mark);
		var context = new CompareContextData();
		context.setOldCommitHash(COMMIT);
		context.setNewCommitHash(COMMIT);
		data.setCompareContext(context);
		return data;
	}

	private CodeComment existingComment() {
		var data = createData();
		var comment = new CodeComment();
		comment.setId(4L);
		comment.setProject(project);
		comment.setUser(user);
		comment.setContent(data.getContent());
		comment.setMark(data.getMark().toMark());
		var context = new CompareContext();
		context.setOldCommitHash(COMMIT);
		context.setNewCommitHash(COMMIT);
		comment.setCompareContext(context);
		when(comments.load(4L)).thenReturn(comment);
		return comment;
	}
}
