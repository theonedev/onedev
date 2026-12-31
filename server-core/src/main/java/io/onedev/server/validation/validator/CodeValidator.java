package io.onedev.server.validation.validator;

import java.util.List;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import org.apache.commons.lang3.StringUtils;

import groovy.text.SimpleTemplateEngine;
import io.onedev.server.annotation.Code;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.util.GroovyUtils;

public class CodeValidator implements ConstraintValidator<Code, Object> {

	private Code annotation;

	@Override
	public void initialize(Code annotation) {
		this.annotation = annotation;
	}

	@Override
	public boolean isValid(Object value, ConstraintValidatorContext context) {
		boolean template = annotation.language().equals(Code.GROOVY_TEMPLATE);
		if (!template && !annotation.language().equals(Code.GROOVY))
			return true;

		// Groovy can execute code during compilation, including when validation runs outside REST.
		if (!SecurityUtils.isAdministrator())
			return true;

		String code = value instanceof List<?> lines ? StringUtils.join(lines, "\n") : (String) value;
		if (StringUtils.isBlank(code))
			return true;

		try {
			if (template)
				new SimpleTemplateEngine().createTemplate(code);
			else
				GroovyUtils.compile(code);
			return true;
		} catch (Exception e) {
			String message = annotation.message();
			if (message.isEmpty())
				message = e.getMessage();
			if (StringUtils.isBlank(message))
				message = template ? "Malformed Groovy template" : "Failed to compile Groovy script";
			context.disableDefaultConstraintViolation();
			context.buildConstraintViolationWithTemplate(message).addConstraintViolation();
			return false;
		}
	}

}
