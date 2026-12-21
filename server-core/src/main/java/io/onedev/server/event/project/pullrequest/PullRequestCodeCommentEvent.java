package io.onedev.server.event.project.pullrequest;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.OneDev;
import io.onedev.server.event.project.CodeSnippetSupport;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.service.CodeCommentService;

public abstract class PullRequestCodeCommentEvent extends PullRequestEvent implements CodeSnippetSupport.SingleComment {

	@Serial
	private static final long serialVersionUID = 1L;
	
	private final Long commentId;
	
	public PullRequestCodeCommentEvent(User user, Date date, PullRequest request, CodeComment comment) {
		super(user, date, request);
		commentId = comment.getId();
	}

	public CodeComment getComment() {
		return OneDev.getInstance(CodeCommentService.class).load(commentId);
	}

}
