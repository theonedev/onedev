package io.onedev.server.model;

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
		@Index(columnList="comment_id"), @Index(columnList="user_id"),
})
public class CodeCommentReply extends EntityComment {
	
	@Serial
	private static final long serialVersionUID = 1L;
	
	public static final String PROP_COMMENT = "comment";

	public static final String PROP_DRAFT = "draft";

	@ManyToOne(fetch=FetchType.LAZY)
	@JoinColumn(nullable=false)
	private CodeComment comment;

	private boolean draft;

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

	public boolean isVisibleTo(@Nullable User user) {
		return !isDraft() || getUser().equals(user);
	}

	@Override
	public AbstractEntity getEntity() {
		return getComment();
	}
	
}
