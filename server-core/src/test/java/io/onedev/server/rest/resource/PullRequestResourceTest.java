package io.onedev.server.rest.resource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Set;

import jakarta.ws.rs.NotAcceptableException;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.subject.Subject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.MockedStatic;

import io.onedev.commons.loader.ImplementationRegistry;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.User;
import io.onedev.server.rest.resource.PullRequestResource.PublishDraftsData;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.CodeCommentService.PublishAction;
import io.onedev.server.service.PullRequestReviewService;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.util.CodeCommentDraft;
import io.onedev.server.util.jackson.ObjectMapperProvider;

class PullRequestResourceTest {

	private final PullRequestResource resource = new PullRequestResource();
	private final PullRequestReviewService reviews = mock(PullRequestReviewService.class);
	private final CodeCommentService comments = mock(CodeCommentService.class);
	private final Subject subject = mock(Subject.class);
	private final User user = new User();
	private final PullRequest request = new PullRequest();
	private final PullRequestUpdate first = new PullRequestUpdate();
	private final PullRequestUpdate second = new PullRequestUpdate();
	private MockedStatic<SecurityUtils> security;

	@BeforeEach
	void setUp() throws Exception {
		var requests = mock(PullRequestService.class);
		FieldUtils.writeField(resource, "pullRequestService", requests, true);
		FieldUtils.writeField(resource, "pullRequestReviewService", reviews, true);
		FieldUtils.writeField(resource, "codeCommentService", comments, true);
		request.setTargetProject(new Project());
		first.setId(5L);
		second.setId(9L);
		request.getUpdates().add(second);
		request.getUpdates().add(first);
		when(requests.load(3L)).thenReturn(request);
		security = mockStatic(SecurityUtils.class);
		security.when(SecurityUtils::getSubject).thenReturn(subject);
		security.when(() -> SecurityUtils.getUser(subject)).thenReturn(user);
		security.when(SecurityUtils::getUser).thenReturn(user);
		security.when(() -> SecurityUtils.canReadCode(request.getProject())).thenReturn(true);
	}

	@AfterEach
	void tearDown() {
		security.close();
	}

	@Test
	void reviewEndpointsUseTheRequestedUpdate() {
		resource.approve(3L, 1, " looks good ");
		resource.requestForChanges(3L, 2, " please revise ");
		security.verify(() -> SecurityUtils.checkWorkOnProject(subject, request.getProject()), times(2));
		verify(reviews).submitDecision(eq(user), eq(first), eq(true), argThat(note -> "looks good".equals(note.get())));
		verify(reviews).submitDecision(eq(user), eq(second), eq(false), argThat(note -> "please revise".equals(note.get())));
		verifyNoInteractions(comments);
	}

	@ParameterizedTest
	@EnumSource(PublishAction.class)
	void publishesCurrentUsersDraftsAndOptionalReviewTogether(PublishAction action) throws Exception {
		var drafts = List.of(new CodeCommentDraft(7L, null), new CodeCommentDraft(7L, 9L));
		when(comments.queryDrafts(user, request)).thenReturn(drafts);
		assertEquals(drafts, resource.getDrafts(3L));
		var mapper = new ObjectMapperProvider(Set.of(), Set.of(), mock(ImplementationRegistry.class), Set.of()).get();
		boolean publishOnly = action == PublishAction.PUBLISH;
		var json = publishOnly ? "{}" : "{\"action\":\"" + action + "\",\"updateNumber\":2,\"note\":\" summary \"}";
		try (var response = resource.publishDrafts(3L, mapper.readValue(json, PublishDraftsData.class))) {
			assertEquals(200, response.getStatus());
		}
		security.verify(() -> SecurityUtils.checkWorkOnProject(request.getProject()));
		verify(comments).publishDrafts(user, second, drafts, action, publishOnly ? null : "summary");
		verifyNoInteractions(reviews);
	}

	@ParameterizedTest
	@EnumSource(value = PublishAction.class, names = {"APPROVE", "REQUEST_CHANGES"})
	void requiresUpdateNumberForReviewDecisions(PublishAction action) {
		var data = new PublishDraftsData();
		data.setAction(action);
		assertThrows(NotAcceptableException.class, () -> resource.publishDrafts(3L, data));
		verifyNoInteractions(comments);
	}

	@Test
	void rejectsEmptyDrafts() {
		assertThrows(NotAcceptableException.class, () -> resource.publishDrafts(3L, new PublishDraftsData()));
		verify(comments).queryDrafts(user, request);
		verifyNoMoreInteractions(comments);
	}

	@Test
	void requiresAuthenticationAndCodeAccessForDrafts() {
		security.when(SecurityUtils::getUser).thenReturn(null);
		assertThrows(UnauthenticatedException.class, () -> resource.getDrafts(3L));
		assertThrows(UnauthenticatedException.class, () -> resource.publishDrafts(3L, new PublishDraftsData()));
		security.when(SecurityUtils::getUser).thenReturn(user);
		security.when(() -> SecurityUtils.canReadCode(request.getProject())).thenReturn(false);
		assertThrows(UnauthorizedException.class, () -> resource.getDrafts(3L));
		assertThrows(UnauthorizedException.class, () -> resource.publishDrafts(3L, new PublishDraftsData()));
		verifyNoInteractions(comments);
	}

}
