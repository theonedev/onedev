package io.onedev.server.validation.validator;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;

import java.util.List;

import org.junit.jupiter.api.Test;

import groovy.text.SimpleTemplateEngine;
import io.onedev.server.model.support.administration.GroovyScript;
import io.onedev.server.model.support.administration.emailtemplates.EmailTemplates;
import io.onedev.server.model.support.workspace.spec.ConfigFile;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.util.GroovyUtils;
import io.onedev.server.validation.HibernateValidationTestSupport;

public class CodeValidatorTest extends HibernateValidationTestSupport {

	@Test
	void validatesScriptsAndTemplatesForAdministrators() {
		try (var security = mockStatic(SecurityUtils.class)) {
			security.when(SecurityUtils::isAdministrator).thenReturn(true);
			assertPaths(validator.validateValue(GroovyScript.class, "content", List.of("def n = 1", "return n")));
			assertPaths(validator.validateValue(GroovyScript.class, "content", List.of("def n =")), "content");
			assertPaths(validator.validate(new EmailTemplates()));
			assertPaths(validator.validateValue(EmailTemplates.class, "alert", "<% if ( %>"), "alert");
		}
	}

	@Test
	void skipsGroovyValidationForNonAdministrators() {
		try (var security = mockStatic(SecurityUtils.class);
				var scripts = mockStatic(GroovyUtils.class);
				var templates = mockConstruction(SimpleTemplateEngine.class)) {
			security.when(SecurityUtils::isAdministrator).thenReturn(false);
			assertPaths(validator.validateValue(GroovyScript.class, "content", List.of("def n =")));
			assertPaths(validator.validateValue(EmailTemplates.class, "alert", "<% if ( %>"));
			assertPaths(validator.validateValue(ConfigFile.class, "content", "plain text"));
			scripts.verifyNoInteractions();
			assertTrue(templates.constructed().isEmpty());
		}
	}

}
