package io.onedev.server.web.component.steplist;

import java.io.Serial;

import io.onedev.server.web.page.base.BaseDependentCssResourceReference;

public class StepListCssResourceReference extends BaseDependentCssResourceReference {

	@Serial
	private static final long serialVersionUID = 1L;

	public StepListCssResourceReference() {
		super(StepListCssResourceReference.class, "step-list.css");
	}

}
