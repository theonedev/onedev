package io.onedev.server.event.project.pullrequest;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;

import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.util.commenttext.CommentText;
import io.onedev.server.util.commenttext.MarkdownText;

public class PullRequestOpened extends PullRequestEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	public static final ActivityDescription DESCRIPTION =
			action("opened", "This pull request was opened");

	public PullRequestOpened(PullRequest request) {
		super(request.getSubmitter(), request.getSubmitDate(), request);
	}

	@Override
	protected CommentText newCommentText() {
		return getRequest().getDescription()!=null? new MarkdownText(getProject(), getRequest().getDescription()): null;
	}

	@Override
	public String getActivityTitle() {
		return "Opened";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return DESCRIPTION;
	}

}
