package io.onedev.server.rest;

import java.io.ByteArrayInputStream;

import jakarta.ws.rs.ClientErrorException;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.DynamicFeature;
import jakarta.ws.rs.container.ResourceInfo;
import jakarta.ws.rs.core.FeatureContext;
import jakarta.ws.rs.core.Response.Status;
import jakarta.ws.rs.ext.Provider;

import org.apache.shiro.authz.UnauthenticatedException;

import io.onedev.server.rest.annotation.AuthenticatedBody;
import io.onedev.server.security.SecurityUtils;

@Provider
public class AuthenticatedBodyFeature implements DynamicFeature {

	@Override
	public void configure(ResourceInfo resourceInfo, FeatureContext context) {
		var body = resourceInfo.getResourceMethod().getAnnotation(AuthenticatedBody.class);
		if (body != null) {
			int limit = body.maxBytes();
			context.register((ContainerRequestFilter) request -> {
				if (SecurityUtils.getUser() == null)
					throw new UnauthenticatedException();
				if (request.getLength() > limit)
					throw new ClientErrorException(Status.REQUEST_ENTITY_TOO_LARGE);
				var bytes = request.getEntityStream().readNBytes(limit + 1);
				if (bytes.length > limit)
					throw new ClientErrorException(Status.REQUEST_ENTITY_TOO_LARGE);
				request.setEntityStream(new ByteArrayInputStream(bytes));
			});
		}
	}

}
