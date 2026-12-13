package io.onedev.server.event.project.pullrequest;

import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;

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
	public String getActivity() {
		return enabled ? "auto-merge commit message changed" : "disabled auto-merge";
	}

	@Override
	public boolean isMinor() {
		return true;
	}

}
