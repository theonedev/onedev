package io.onedev.server.security;

import java.io.IOException;

import org.apache.shiro.subject.support.SubjectThreadState;
import org.apache.shiro.web.servlet.ShiroFilter;
import org.apache.shiro.web.subject.WebSubject;

import jakarta.inject.Singleton;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;

@Singleton
public class DefaultShiroFilter extends ShiroFilter {

	@Override
	protected WebSubject createSubject(ServletRequest request, ServletResponse response) {
		var session = ((HttpServletRequest) request).getSession(false);
		if (session == null)
			return super.createSubject(request, response);

		// Jetty temporarily hides the session while Shiro rotates its ID. Let one
		// request restore and save the remembered identity before others read it.
		synchronized (session) {
			return super.createSubject(request, response);
		}
	}

	@Override
	protected void executeChain(ServletRequest request, ServletResponse response, FilterChain chain)
			throws IOException, ServletException {
		// Shiro uses scoped values on Java 25+, while our authentication filters
		// replace the subject in ThreadContext. Restore that state after every request.
		var threadState = new SubjectThreadState(org.apache.shiro.SecurityUtils.getSubject());
		try {
			threadState.bind();
			super.executeChain(request, response, chain);
		} finally {
			threadState.restore();
		}
	}

}
