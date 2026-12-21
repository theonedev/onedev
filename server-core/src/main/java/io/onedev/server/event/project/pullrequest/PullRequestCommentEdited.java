package io.onedev.server.event.project.pullrequest;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.OneDev;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.PullRequestCommentService;
import io.onedev.server.model.PullRequestComment;
import io.onedev.server.security.SecurityUtils;

public class PullRequestCommentEdited extends PullRequestEvent {

	@Serial
	private static final long serialVersionUID = 1L;
	
	private final Long commentId;
	
	public PullRequestCommentEdited(PullRequestComment comment) {
		super(SecurityUtils.getUser(), new Date(), comment.getRequest());
		this.commentId = comment.getId();
	}
	
	public PullRequestComment getComment() {
		return OneDev.getInstance(PullRequestCommentService.class).load(commentId);
	}

	@Override
	public boolean isMinor() {
		return true;
	}

	@Override
	public String getActivityTitle() {
		return "Comment edited";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("edited a comment", "A comment was edited");
	}

}
