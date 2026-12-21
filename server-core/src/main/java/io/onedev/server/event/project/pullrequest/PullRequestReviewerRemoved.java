package io.onedev.server.event.project.pullrequest;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.OneDev;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.UserService;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;

public class PullRequestReviewerRemoved extends PullRequestEvent {

	@Serial
	private static final long serialVersionUID = 1L;
	
	private final Long reviewerId;
	
	public PullRequestReviewerRemoved(User user, Date date, PullRequest request, User reviewer) {
		super(user, date, request);
		reviewerId = reviewer.getId();
	}

	@Override
	public boolean isMinor() {
		return true;
	}
	
	@Override
	public String getActivityTitle() {
		return "Reviewer removed";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("removed " + getReviewer().getDisplayName() + " as a reviewer");
	}

	public User getReviewer() {
		return OneDev.getInstance(UserService.class).load(reviewerId);
	}

}
