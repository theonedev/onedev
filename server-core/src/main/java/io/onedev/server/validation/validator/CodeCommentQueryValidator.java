package io.onedev.server.validation.validator;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import io.onedev.commons.utils.StringUtils;
import io.onedev.server.model.Project;
import io.onedev.server.annotation.CodeCommentQuery;

public class CodeCommentQueryValidator implements ConstraintValidator<CodeCommentQuery, String> {

	private String message;

	private boolean withCurrentUserCriteria;
	
	@Override
	public void initialize(CodeCommentQuery constraintAnnotation) {
		message = constraintAnnotation.message();
		withCurrentUserCriteria = constraintAnnotation.withCurrentUserCriteria();
	}

	@Override
	public boolean isValid(String value, ConstraintValidatorContext constraintContext) {
		if (value == null) {
			return true;
		} else {
			Project project = Project.get();
			try {
				io.onedev.server.search.entity.codecomment.CodeCommentQuery.parse(project, value, withCurrentUserCriteria);
				return true;
			} catch (Exception e) {
				constraintContext.disableDefaultConstraintViolation();
				String message = this.message;
				if (message.length() == 0) {
					if (StringUtils.isNotBlank(e.getMessage()))
						message = e.getMessage();
					else
						message = "Malformed query";
				}
				
				constraintContext.buildConstraintViolationWithTemplate(message).addConstraintViolation();
				return false;
			}
		}
	}
	
}
