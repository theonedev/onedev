package io.onedev.server.rest.resource;

import static org.mockito.Mockito.*;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.subject.Subject;
import org.junit.jupiter.api.Test;

import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.User;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.PullRequestReviewService;
import io.onedev.server.service.PullRequestService;

class PullRequestResourceTest {

	@Test
	void reviewEndpointsUseTheRequestedUpdate() throws Exception {
		var resource = new PullRequestResource();
		var requests = mock(PullRequestService.class);
		var reviews = mock(PullRequestReviewService.class);
		FieldUtils.writeField(resource, "pullRequestService", requests, true);
		FieldUtils.writeField(resource, "pullRequestReviewService", reviews, true);
		var subject = mock(Subject.class);
		var request = new PullRequest();
		request.setTargetProject(new Project());
		var first = new PullRequestUpdate();
		first.setId(5L);
		var second = new PullRequestUpdate();
		second.setId(9L);
		request.getUpdates().add(second);
		request.getUpdates().add(first);
		when(requests.load(3L)).thenReturn(request);
		try (var security = mockStatic(SecurityUtils.class)) {
			security.when(SecurityUtils::getSubject).thenReturn(subject);
			security.when(() -> SecurityUtils.getUser(subject)).thenReturn(new User());
			security.when(() -> SecurityUtils.canReadCode(request.getProject())).thenReturn(true);
			resource.approve(3L, 1, " looks good ");
			resource.requestForChanges(3L, 2, " please revise ");
			verify(reviews).submitDecision(eq(subject), eq(first), eq(true), argThat(note -> "looks good".equals(note.get())));
			verify(reviews).submitDecision(eq(subject), eq(second), eq(false), argThat(note -> "please revise".equals(note.get())));
		}
	}

}
