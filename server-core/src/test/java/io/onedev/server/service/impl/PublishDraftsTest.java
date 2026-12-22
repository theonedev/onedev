package io.onedev.server.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.subject.Subject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import io.onedev.server.OneDev;
import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.event.project.pullrequest.PullRequestCodeCommentDraftsPublished;
import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.model.AbstractEntity;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestChange;
import io.onedev.server.model.PullRequestComment;
import io.onedev.server.model.PullRequestReview;
import io.onedev.server.model.PullRequestReview.Status;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.User;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestApproveData;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestRequestedForChangesData;
import io.onedev.server.persistence.dao.Dao;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.CodeCommentService.PublishAction;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.util.CodeCommentDraft;

class PublishDraftsTest {

	private final Subject subject = mock(Subject.class);
	private final User user = new User();
	private final PullRequest request = new PullRequest();
	private final PullRequestUpdate update = new PullRequestUpdate();
	private final PullRequestReview review = new PullRequestReview();
	private final ListenerRegistry listeners = mock(ListenerRegistry.class);
	private final CodeComment thread = new CodeComment();
	private final CodeCommentReply reply = new CodeCommentReply();
	private final List<CodeCommentDraft> drafts = List.of(new CodeCommentDraft(1L, null), new CodeCommentDraft(1L, 2L));
	private final PullRequestService requests = mock(PullRequestService.class);
	private final CodeCommentService comments = mock(CodeCommentService.class);
	private final CodeCommentReplyService replies = mock(CodeCommentReplyService.class);
	private final DefaultCodeCommentService service = new DefaultCodeCommentService();

	PublishDraftsTest() throws IllegalAccessException {
		user.setId(1L);
		request.setId(1L);
		request.setTargetProject(new Project());
		update.setRequest(request);
		update.setId(1L);
		request.getUpdates().add(update);
		review.setUser(user);
		review.setRequest(request);
		review.setId(1L);
		request.getReviews().add(review);
		thread.setId(1L);
		thread.setDraft(true);
		reply.setId(2L);
		reply.setComment(thread);
		reply.setDraft(true);

		var reviews = new DefaultPullRequestReviewService();
		var changes = new DefaultPullRequestChangeService();
		var prComments = new DefaultPullRequestCommentService();
		var dao = mock(Dao.class);
		doAnswer(invocation -> {
			AbstractEntity entity = invocation.getArgument(0);
			if (entity.isNew())
				entity.setId(1L);
			return null;
		}).when(dao).persist(any());
		for (var target : List.of(service, reviews, changes, prComments)) {
			FieldUtils.writeField(target, "listenerRegistry", listeners, true);
			FieldUtils.writeField(target, "dao", dao, true);
		}
		FieldUtils.writeField(changes, "commentService", prComments, true);
		FieldUtils.writeField(service, "changeService", changes, true);
		FieldUtils.writeField(service, "commentService", prComments, true);
		FieldUtils.writeField(reviews, "pullRequestService", requests, true);
		FieldUtils.writeField(service, "reviewService", reviews, true);
		FieldUtils.writeField(service, "codeCommentReplyService", replies, true);
	}

	private void withDrafts(Runnable operation) {
		try (var security = mockStatic(SecurityUtils.class); var app = mockStatic(OneDev.class)) {
			security.when(() -> SecurityUtils.getUser(subject)).thenReturn(user);
			security.when(() -> SecurityUtils.canReadCode(subject, request.getProject())).thenReturn(true);
			app.when(() -> OneDev.getInstance(CodeCommentService.class)).thenReturn(comments);
			app.when(() -> OneDev.getInstance(CodeCommentReplyService.class)).thenReturn(replies);
			when(comments.load(1L)).thenReturn(thread);
			when(replies.load(2L)).thenReturn(reply);
			operation.run();
		}
	}

	private void publish(PublishAction action, String note) {
		withDrafts(() -> service.publishDrafts(subject, update, drafts, action, note));
	}

	@ParameterizedTest
	@EnumSource(PublishAction.class)
	void publishesOnlyDisplayedDraftsAsOneActivity(PublishAction action) {
		publish(action, "Review note");
		var event = ArgumentCaptor.forClass(PullRequestCodeCommentDraftsPublished.class);
		verify(listeners).post(event.capture());
		verifyNoMoreInteractions(listeners);
		assertEquals(drafts, event.getValue().getDrafts());
		assertFalse(thread.isDraft());
		assertFalse(reply.isDraft());
		assertEquals(thread.getCreateDate().getTime() + 1, reply.getDate().getTime());
		assertEquals(event.getValue().getDate(), reply.getDate());
		assertEquals(reply.getDate(), thread.getLastActivity().getDate());
		assertEquals("added reply", thread.getLastActivity().getDescription());
		assertEquals(1, request.getCommentCount());
		verify(service.dao).persist(argThat(it -> it instanceof PullRequestComment note
				&& note.getContent().equals("Review note") && note.getUser().equals(user)));
		if (action == PublishAction.PUBLISH) {
			verify(requests, never()).lockForUpdate(request);
			assertEquals(Status.PENDING, review.getStatus());
			assertTrue(request.getChanges().isEmpty());
		} else {
			verify(requests).lockForUpdate(request);
			assertSame(update, review.getUpdate());
			assertEquals(1, request.getChanges().size());
			PullRequestChange change = request.getChanges().iterator().next();
			if (action == PublishAction.APPROVE) {
				assertEquals(Status.APPROVED, review.getStatus());
				assertInstanceOf(PullRequestApproveData.class, change.getData());
			} else {
				assertEquals(Status.REQUESTED_FOR_CHANGES, review.getStatus());
				assertInstanceOf(PullRequestRequestedForChangesData.class, change.getData());
			}
		}
	}

	@ParameterizedTest
	@EnumSource(PublishAction.class)
	void noCommentWithoutNote(PublishAction action) {
		publish(action, null);
		assertEquals(0, request.getCommentCount());
		verify(listeners).post(isA(PullRequestCodeCommentDraftsPublished.class));
		verifyNoMoreInteractions(listeners);
	}

	@Test
	void publishesOnlyTheSuppliedReply() {
		var selected = List.of(drafts.get(1));
		withDrafts(() -> service.publishDrafts(subject, update, selected, PublishAction.PUBLISH, null));
		assertTrue(thread.isDraft());
		assertFalse(reply.isDraft());
		var event = ArgumentCaptor.forClass(PullRequestCodeCommentDraftsPublished.class);
		verify(listeners).post(event.capture());
		assertEquals(selected, event.getValue().getDrafts());
		assertEquals("Commented", event.getValue().getActivityTitle());
		assertEquals("Alice published 1 reply", event.getValue().getActivityDescription().format("Alice"));
		assertEquals(event.getValue().getDate(), reply.getDate());
	}

	@Test
	void deletesOnlySelectedReplyWithoutLockingRequest() {
		withDrafts(() -> service.deleteDrafts(subject, request.getProject(), List.of(drafts.get(1))));
		verify(replies).delete(reply);
		verify(service.dao, never()).remove(thread);
		verify(requests, never()).lockForUpdate(request);
	}

	@Test
	void deletesThreadWithoutDeletingItsRepliesTwice() {
		withDrafts(() -> service.deleteDrafts(subject, request.getProject(), drafts));
		verify(service.dao).remove(thread);
		verify(replies, never()).delete(reply);
	}

	@ParameterizedTest
	@EnumSource(value = PublishAction.class, names = {"APPROVE", "REQUEST_CHANGES"})
	void revisesExistingDecisionWhenPublishingDrafts(PublishAction action) {
		review.setUpdate(update);
		review.setStatus(action == PublishAction.APPROVE ? Status.REQUESTED_FOR_CHANGES : Status.APPROVED);

		publish(action, null);

		assertEquals(action == PublishAction.APPROVE ? Status.APPROVED : Status.REQUESTED_FOR_CHANGES, review.getStatus());
		assertFalse(thread.isDraft());
		assertFalse(reply.isDraft());
		assertEquals(1, request.getChanges().size());
		verify(listeners).post(isA(PullRequestCodeCommentDraftsPublished.class));
		verifyNoMoreInteractions(listeners);
	}

	@Test
	void rejectsExcludedReviewerBeforePublishingAnything() {
		review.setStatus(Status.EXCLUDED);
		assertThrows(NotAcceptableException.class, () -> publish(PublishAction.REQUEST_CHANGES, null));
		assertTrue(thread.isDraft());
		assertTrue(reply.isDraft());
		assertTrue(request.getChanges().isEmpty());
		verifyNoInteractions(listeners);
	}
}
