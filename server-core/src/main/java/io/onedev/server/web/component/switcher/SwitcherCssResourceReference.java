package io.onedev.server.web.component.switcher;

import java.io.Serial;

import io.onedev.server.web.page.base.BaseDependentCssResourceReference;

public class SwitcherCssResourceReference extends BaseDependentCssResourceReference {

	@Serial
	private static final long serialVersionUID = 1L;

	public SwitcherCssResourceReference() {
		super(SwitcherCssResourceReference.class, "switcher.css");
	}

}
