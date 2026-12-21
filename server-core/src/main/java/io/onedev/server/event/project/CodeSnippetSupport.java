package io.onedev.server.event.project;

import static java.util.Objects.requireNonNull;

import io.onedev.server.model.CodeComment;
import io.onedev.server.notification.HtmlTextRenderer;
import io.onedev.server.notification.NotificationBody;
import io.onedev.server.notification.NotificationRenderer;

/** Events with code always have a body, even when the source is unavailable. */
public interface CodeSnippetSupport {

	void renderBody(NotificationRenderer renderer, boolean includeCode);

	/** Email callers must verify code-read permission for every recipient. */
	default NotificationBody getBodyWithCode() {
		var renderer = new HtmlTextRenderer();
		renderBody(renderer, true);
		return requireNonNull(renderer.getBody());
	}

	/** A single snippet belongs immediately before the event comment or reply. */
	interface SingleComment extends CodeSnippetSupport {

		CodeComment getComment();

	}

}
