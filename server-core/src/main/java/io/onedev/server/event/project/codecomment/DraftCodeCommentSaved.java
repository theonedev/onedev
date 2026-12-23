package io.onedev.server.event.project.codecomment;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.model.CodeComment;

/**
 * Draft comments and replies share the thread's attachment group. Keep this
 * event separate from CodeCommentEvent to avoid publishing private activity.
 */
public class DraftCodeCommentSaved extends ProjectEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	private final Long commentId;

	private final String attachmentGroup;

	public DraftCodeCommentSaved(CodeComment comment) {
		super(null, new Date(), comment.getProject());
		commentId = comment.getId();
		attachmentGroup = comment.getAttachmentGroup();
	}

	public Long getCommentId() {
		return commentId;
	}

	public String getAttachmentGroup() {
		return attachmentGroup;
	}

}
