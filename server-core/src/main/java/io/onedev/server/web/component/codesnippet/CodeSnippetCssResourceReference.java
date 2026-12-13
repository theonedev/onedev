package io.onedev.server.web.component.codesnippet;

import java.io.Serial;

import io.onedev.server.web.page.base.BaseDependentCssResourceReference;

public class CodeSnippetCssResourceReference extends BaseDependentCssResourceReference {

	@Serial
	private static final long serialVersionUID = 1L;

	public CodeSnippetCssResourceReference() {
		super(CodeSnippetCssResourceReference.class, "code-snippet.css");
	}

}
