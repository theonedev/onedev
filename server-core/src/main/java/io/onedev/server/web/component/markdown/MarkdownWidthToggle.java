package io.onedev.server.web.component.markdown;

import org.apache.wicket.markup.ComponentTag;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.head.JavaScriptHeaderItem;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.request.cycle.RequestCycle;
import org.apache.wicket.request.http.WebRequest;

/**
 * Toggles between normal and full width display of rendered markdown files. The
 * setting is stored in a cookie and applies to all markdown file displays.
 */
public class MarkdownWidthToggle extends WebMarkupContainer {

	public static final String COOKIE_FULL_WIDTH = "markdown.fullWidth";

	public MarkdownWidthToggle(String id) {
		super(id);
	}

	public static boolean isFullWidth() {
		var cookie = ((WebRequest) RequestCycle.get().getRequest()).getCookie(COOKIE_FULL_WIDTH);
		return cookie != null && Boolean.parseBoolean(cookie.getValue());
	}

	@Override
	protected void onComponentTag(ComponentTag tag) {
		super.onComponentTag(tag);
		boolean fullWidth = isFullWidth();
		tag.append("class", "markdown-width-toggle", " ");
		if (fullWidth)
			tag.append("class", "active", " ");
		tag.put("aria-pressed", String.valueOf(fullWidth));
		tag.put("role", "button");
		if (tag.getName().equals("a"))
			tag.put("href", "javascript:;");
		tag.put("onclick", "onedev.server.markdown.toggleFullWidth();");
	}

	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(JavaScriptHeaderItem.forReference(new MarkdownResourceReference()));
	}

}
