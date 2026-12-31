package io.onedev.server.ai;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import jakarta.ws.rs.ClientErrorException;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ResourceInfo;
import jakarta.ws.rs.core.FeatureContext;

import org.apache.shiro.authz.UnauthenticatedException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import io.onedev.server.git.pullrequest.PullRequestRebase;
import io.onedev.server.model.User;
import io.onedev.server.rest.AuthenticatedBodyFeature;
import io.onedev.server.security.SecurityUtils;

class TodRebaseBodyTest {

	private ContainerRequestFilter filterFor(Method method) {
		var info = mock(ResourceInfo.class);
		when(info.getResourceMethod()).thenReturn(method);
		var context = mock(FeatureContext.class);
		new AuthenticatedBodyFeature().configure(info, context);
		var filter = ArgumentCaptor.forClass(ContainerRequestFilter.class);
		verify(context).register(filter.capture());
		return filter.getValue();
	}

	@Test
	void rejectsAnonymousAndOversizedRequestsBeforeReading() throws Exception {
		var filters = List.of(
				filterFor(TodResource.class.getMethod("rebasePullRequest", String.class, String.class, Map.class)),
				filterFor(TodResource.class.getMethod("resolvePullRequestRebaseConflicts", String.class,
						String.class, String.class, PullRequestRebase.Input.class)));
		try (var security = mockStatic(SecurityUtils.class)) {
			var request = mock(ContainerRequestContext.class);
			when(request.getLength()).thenReturn(24 * 1024 * 1024 + 1);
			for (var filter : filters)
				assertThrows(UnauthenticatedException.class, () -> filter.filter(request));
			security.when(SecurityUtils::getUser).thenReturn(new User());
			for (var filter : filters) {
				var error = assertThrows(ClientErrorException.class, () -> filter.filter(request));
				assertEquals(413, error.getResponse().getStatus());
			}
			verify(request, never()).getEntityStream();
		}
	}

	@Test
	void boundsTheEntireBodyWithoutContentLength() throws Exception {
		var filter = filterFor(TodResource.class.getMethod("rebasePullRequest", String.class, String.class, Map.class));
		try (var security = mockStatic(SecurityUtils.class)) {
			security.when(SecurityUtils::getUser).thenReturn(new User());
			var request = mock(ContainerRequestContext.class);
			when(request.getLength()).thenReturn(-1);
			var body = new byte[1024];
			when(request.getEntityStream()).thenReturn(new ByteArrayInputStream(body), new ByteArrayInputStream(new byte[1025]));
			filter.filter(request);
			var stream = ArgumentCaptor.forClass(InputStream.class);
			verify(request).setEntityStream(stream.capture());
			assertArrayEquals(body, stream.getValue().readAllBytes());
			var error = assertThrows(ClientErrorException.class, () -> filter.filter(request));
			assertEquals(413, error.getResponse().getStatus());
		}
	}
}
