package io.onedev.server.model.support.pullrequest.changedata;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;

import io.onedev.server.model.support.ActivityDescription;

public class PullRequestWorkInProgressChangeData extends PullRequestChangeData {

	@Serial
	private static final long serialVersionUID = 1L;

	private final boolean workInProgress;

	public PullRequestWorkInProgressChangeData(boolean workInProgress) {
		this.workInProgress = workInProgress;
	}

	public boolean isWorkInProgress() {
		return workInProgress;
	}

	@Override
	public String getActivityTitle() {
		return workInProgress ? "Marked as WIP" : "Ready for review";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action(workInProgress ? "marked this pull request as a work in progress"
				: "marked this pull request as ready for review");
	}

	@Override
	public ActivityDescription getShortActivityDescription() {
		return action(workInProgress ? "marked as WIP" : "marked as ready for review");
	}

}
