package io.onedev.server.event.project.codecomment;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;

import io.onedev.server.event.project.CodeSnippetSupport;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.util.commenttext.CommentText;
import io.onedev.server.util.commenttext.MarkdownText;

public class CodeCommentCreated extends CodeCommentEvent implements CodeSnippetSupport.SingleComment {

	@Serial
	private static final long serialVersionUID = 1L;

	public static final ActivityDescription DESCRIPTION =
			action("added this comment", "A comment was added");

	public CodeCommentCreated(CodeComment comment) {
		super(comment.getUser(), comment.getCreateDate(), comment);
	}

	@Override
	protected CommentText newCommentText() {
		return new MarkdownText(getProject(), getComment().getContent());
	}

	@Override
	public String getActivityTitle() {
		return "Comment added";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return DESCRIPTION;
	}

}
