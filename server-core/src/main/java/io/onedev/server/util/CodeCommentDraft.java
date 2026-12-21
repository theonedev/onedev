package io.onedev.server.util;

import java.io.Serializable;

import org.jspecify.annotations.Nullable;

import io.onedev.server.OneDev;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.UrlService;

/** Identifies a draft across Wicket requests and in the publication event. */
public record CodeCommentDraft(Long commentId, @Nullable Long replyId) implements Serializable {

	public CodeComment comment() {
		return OneDev.getInstance(CodeCommentService.class).load(commentId);
	}

	public CodeCommentReply reply() {
		return OneDev.getInstance(CodeCommentReplyService.class).load(replyId);
	}

	public String content() {
		return replyId == null ? comment().getContent() : reply().getContent();
	}

	public String fileLocation() {
		return comment().getFileLocation();
	}

	public String notificationLabel() {
		return (replyId == null ? "Comment on " : "Reply on ") + fileLocation();
	}

	public String url(boolean withRootUrl) {
		var urls = OneDev.getInstance(UrlService.class);
		return replyId == null ? urls.urlFor(comment(), withRootUrl) : urls.urlFor(reply(), withRootUrl);
	}

}
