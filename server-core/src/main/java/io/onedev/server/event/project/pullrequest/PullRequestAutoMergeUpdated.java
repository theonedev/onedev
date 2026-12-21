package io.onedev.server.event.project.pullrequest;

import static io.onedev.server.model.support.ActivityDescription.action;

import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.model.support.ActivityDescription;

import java.io.Serial;
import java.util.Date;

public class PullRequestAutoMergeUpdated extends PullRequestEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	private final boolean enabled;

	public PullRequestAutoMergeUpdated(User user, PullRequest request) {
		super(user, new Date(), request);
		enabled = request.getAutoMerge().isEnabled();
	}

	@Override
	public String getActivityTitle() {
		return enabled ? "Auto-merge commit message changed" : "Auto-merge disabled";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action(enabled ? "changed the auto-merge commit message" : "disabled auto-merge");
	}

	@Override
	public boolean isMinor() {
		return true;
	}

}
