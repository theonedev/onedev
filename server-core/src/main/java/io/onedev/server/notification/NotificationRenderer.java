package io.onedev.server.notification;

import io.onedev.server.util.CodeCommentSnippet;
import io.onedev.server.util.commenttext.CommentText;

/**
 * Events deliver content in display order. Each destination handles its own
 * formatting, escaping and spacing. A summary-only event makes no calls.
 */
public interface NotificationRenderer {

	void comment(CommentText comment);

	void detail(ActivityDetail detail);

	void file(String label, String url);

	void snippet(CodeCommentSnippet snippet);

	/** Destinations supporting thread-specific replies can offer an action after the comment. */
	default void replyToCodeComment(Long commentId) {
	}

}
