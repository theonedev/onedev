package io.onedev.server.rest.resource;

import static org.mockito.Mockito.*;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.subject.Subject;
import org.junit.jupiter.api.Test;

import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.User;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.PullRequestReviewService;
import io.onedev.server.service.PullRequestUpdateService;

class PullRequestResourceTest {

	@Test
	void reviewEndpointsUseTheRequestedUpdate() throws Exception {
		var resource = new PullRequestResource();
		var updates = mock(PullRequestUpdateService.class);
		var reviews = mock(PullRequestReviewService.class);
		FieldUtils.writeField(resource, "pullRequestUpdateService", updates, true);
		FieldUtils.writeField(resource, "pullRequestReviewService", reviews, true);
		var subject = mock(Subject.class);
		var update = new PullRequestUpdate();
		update.setId(3L);
		when(updates.load(3L)).thenReturn(update);
		try (var security = mockStatic(SecurityUtils.class)) {
			security.when(SecurityUtils::getSubject).thenReturn(subject);
			security.when(() -> SecurityUtils.getUser(subject)).thenReturn(new User());
			resource.approve(3L, " looks good ");
			resource.requestForChanges(3L, " please revise ");
			verify(reviews).submitDecision(eq(subject), eq(update), eq(true), argThat(note -> "looks good".equals(note.get())));
			verify(reviews).submitDecision(eq(subject), eq(update), eq(false), argThat(note -> "please revise".equals(note.get())));
		}
	}

}
