package io.onedev.server.model;

import static io.onedev.server.model.CodeCommentReply.PROP_MESSAGE_ID;

import java.io.Serial;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import io.onedev.server.model.support.EntityComment;

@Entity
@Table(indexes={
		@Index(columnList="comment_id"), @Index(columnList="user_id"), @Index(columnList=PROP_MESSAGE_ID)
})
public class CodeCommentReply extends EntityComment {
	
	@Serial
	private static final long serialVersionUID = 1L;
	
	public static final String PROP_COMMENT = "comment";

	public static final String PROP_DRAFT = "draft";

	public static final String PROP_MESSAGE_ID = "messageId";

	@ManyToOne(fetch=FetchType.LAZY)
	@JoinColumn(nullable=false)
	private CodeComment comment;

	private boolean draft;

	private String messageId;

	public CodeComment getComment() {
		return comment;
	}

	public void setComment(CodeComment comment) {
		this.comment = comment;
	}

	public boolean isDraft() {
		return draft;
	}

	public void setDraft(boolean draft) {
		this.draft = draft;
	}

	public @Nullable String getMessageId() {
		return messageId;
	}

	public void setMessageId(@Nullable String messageId) {
		this.messageId = messageId;
	}

	public boolean isVisibleTo(@Nullable User user) {
		return !isDraft() || getUser().equals(user);
	}

	@Override
	public AbstractEntity getEntity() {
		return getComment();
	}
	
}
