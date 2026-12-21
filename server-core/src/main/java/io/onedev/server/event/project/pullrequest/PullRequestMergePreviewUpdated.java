package io.onedev.server.event.project.pullrequest;

import static io.onedev.server.model.support.ActivityDescription.statement;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.ActivityDescription;

public class PullRequestMergePreviewUpdated extends PullRequestEvent {
	
	@Serial
	private static final long serialVersionUID = 1L;

	public PullRequestMergePreviewUpdated(PullRequest request) {
		super(null, new Date(), request);
	}

	@Override
	public String getActivityTitle() {
		return "Merge preview updated";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return statement("The merge preview was updated");
	}

	@Override
	public boolean isMinor() {
		return true;
	}

}
