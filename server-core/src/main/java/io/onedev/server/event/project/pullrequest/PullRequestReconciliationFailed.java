package io.onedev.server.event.project.pullrequest;

import static io.onedev.server.model.support.ActivityDescription.statement;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.ActivityDescription;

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
	public String getActivityTitle() {
		return "Reconciliation failed";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return statement("Reconciliation failed");
	}

}
