package io.onedev.server.event.project.pullrequest;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.OneDev;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.UserService;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;

public class PullRequestAssigned extends PullRequestEvent {

	@Serial
	private static final long serialVersionUID = 1L;
	
	private final Long assigneeId;
	
	public PullRequestAssigned(User user, Date date, PullRequest request, User assignee) {
		super(user, date, request);
		assigneeId = assignee.getId();
	}

	@Override
	public boolean isMinor() {
		return true;
	}
	
	@Override
	public String getActivityTitle() {
		return "Assigned";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		var assignee = getAssignee().getDisplayName();
		return action("assigned this pull request to " + assignee, "This pull request was assigned to " + assignee);
	}

	public User getAssignee() {
		return OneDev.getInstance(UserService.class).load(assigneeId);
	}

}
