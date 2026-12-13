package io.onedev.server.event.project.pullrequest;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.model.PullRequest;

public class PullRequestReconciliationFailed extends PullRequestEvent {
	
	@Serial
	private static final long serialVersionUID = 1L;

	public PullRequestReconciliationFailed(PullRequest request) {
		super(null, new Date(), request);
	}

	@Override
	public boolean isMinor() {
		return true;
	}
	
	@Override
	public String getActivity() {
		return "reconciliation failed";
	}

}
