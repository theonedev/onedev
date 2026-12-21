package io.onedev.server.event.project.issue;

import static io.onedev.server.model.support.ActivityDescription.action;

import io.onedev.server.OneDev;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.IssueCommentService;
import io.onedev.server.model.IssueComment;
import io.onedev.server.security.SecurityUtils;

import java.io.Serial;
import java.util.Date;

public class IssueCommentEdited extends IssueEvent {

	@Serial
	private static final long serialVersionUID = 1L;
	
	private final Long commentId;
	
	public IssueCommentEdited(IssueComment comment) {
		super(SecurityUtils.getUser(), new Date(), comment.getIssue());
		this.commentId = comment.getId();
	}
	
	public IssueComment getComment() {
		return OneDev.getInstance(IssueCommentService.class).load(commentId);
	}
	
	@Override
	public boolean affectsListing() {
		return false;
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
