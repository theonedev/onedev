package io.onedev.server.rest;

import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.ext.Provider;

import org.apache.shiro.authz.UnauthorizedException;

import io.onedev.server.rest.annotation.AdministratorOnly;
import io.onedev.server.security.SecurityUtils;

@Provider
@AdministratorOnly
@Priority(Priorities.AUTHORIZATION)
public class AdministratorOnlyFilter implements ContainerRequestFilter {

	@Override
	public void filter(ContainerRequestContext requestContext) {
		if (!SecurityUtils.isAdministrator())
			throw new UnauthorizedException();
	}

}
