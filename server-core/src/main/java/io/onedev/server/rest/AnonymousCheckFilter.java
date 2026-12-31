package io.onedev.server.rest;

import java.io.IOException;

import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ResourceInfo;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.ext.Provider;

import org.apache.shiro.authz.UnauthenticatedException;

import io.onedev.server.rest.annotation.Api;
import io.onedev.server.rest.resource.ApiHelpResource;
import io.onedev.server.rest.resource.ServerResource;
import io.onedev.server.rest.resource.TriggerJobResource;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.SettingService;

@Provider
@Priority(Priorities.AUTHENTICATION)
public class AnonymousCheckFilter implements ContainerRequestFilter {

	private final SettingService settingService;
	
	@Context
	private ResourceInfo resourceInfo;
	
	@Context
	private HttpServletRequest request;
	
	@Inject
	public AnonymousCheckFilter(SettingService settingService) {
		this.settingService = settingService;
	}
	
	@Override
	public void filter(ContainerRequestContext requestContext) throws IOException {
		Api api = resourceInfo.getResourceClass().getAnnotation(Api.class);
		// JSON help is hidden from the resource list, but follows the help pages' access policy.
		if ((api == null || !api.internal() || resourceInfo.getResourceClass() == ApiHelpResource.class)
				&& SecurityUtils.isAnonymous()
				&& resourceInfo.getResourceClass() != TriggerJobResource.class
				&& resourceInfo.getResourceClass() != ServerResource.class) {
			String method = request.getMethod();
			if (method.equals("POST") || method.equals("DELETE") || method.equals("PUT") 
					|| !settingService.getSecuritySetting().isEnableAnonymousAccess()) {
				throw new UnauthenticatedException();
			}
		}
	}

}
