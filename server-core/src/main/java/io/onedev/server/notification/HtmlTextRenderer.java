package io.onedev.server.notification;

import static org.unbescape.html.HtmlEscape.escapeHtml5;

import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

import io.onedev.server.util.CodeCommentSnippet;
import io.onedev.server.util.commenttext.CommentText;

/** Renders ordered notification content as HTML and plain text in a single pass. */
public final class HtmlTextRenderer implements NotificationRenderer {

	private final StringBuilder html = new StringBuilder();
	private final StringBuilder text = new StringBuilder();

	// Null until the first part, even if that part renders as an empty string.
	private @Nullable String textSeparator;

	/** Returns {@code null} if the event supplied no content, so the template can omit the body. */
	public @Nullable NotificationBody getBody() {
		if (textSeparator == null)
			return null;
		return new NotificationBody(html.toString(), text.toString());
	}

	/** A compact detail keeps all file links and comments together when snippets are omitted. */
	public ActivityDetail getDetail() {
		return new ActivityDetail(html.toString(), text.toString());
	}

	private void appendText(String content, String nextSeparator) {
		if (textSeparator != null)
			text.append(textSeparator);
		text.append(content);
		textSeparator = nextSeparator;
	}

	@Override
	public void comment(CommentText comment) {
		html.append(comment.getHtmlContent());
		appendText(comment.getPlainContent().stripTrailing(), "\n\n");
	}

	@Override
	public void detail(ActivityDetail detail) {
		html.append(detail.getHtmlVersion());
		appendText(detail.getTextVersion(), "\n\n");
	}

	@Override
	public void file(String label, String url) {
		html.append("<hr><p><a href='").append(escapeHtml5(url)).append("'>")
				.append(escapeHtml5(label)).append("</a></p>");
		appendText(label + " (" + url + ")", "\n");
	}

	@Override
	public void snippet(CodeCommentSnippet snippet) {
		var source = snippet.format();
		html.append("<pre style='background:#f6f8fa;color:#24292f;padding:10px;overflow:auto;tab-size:4'>")
				.append(escapeHtml5(source)).append("</pre>");
		appendText(StringUtils.chomp(source), "\n\n");
	}

}
