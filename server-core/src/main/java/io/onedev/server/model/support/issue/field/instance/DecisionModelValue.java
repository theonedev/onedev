package io.onedev.server.model.support.issue.field.instance;

import java.io.Serial;

import io.onedev.server.annotation.Editable;

/**
 * The specified value is used as a fallback when the decision model cannot decide confidently.
 */
@Editable
public class DecisionModelValue extends SpecifiedValue {

	@Serial
	private static final long serialVersionUID = 1L;

	public static final String DISPLAY_NAME = "Use decision model";

}
