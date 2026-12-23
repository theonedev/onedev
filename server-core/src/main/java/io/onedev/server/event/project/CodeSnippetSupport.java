package io.onedev.server.event.project;

import io.onedev.server.model.CodeComment;

/** Marks events whose notifications include code comments and available source snippets. */
public interface CodeSnippetSupport {

	/** A single snippet belongs immediately before the event comment or reply. */
	interface SingleComment extends CodeSnippetSupport {

		CodeComment getComment();

	}

}
