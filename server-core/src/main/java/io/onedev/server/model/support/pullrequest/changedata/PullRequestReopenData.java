package io.onedev.server.model.support.pullrequest.changedata;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;

import io.onedev.server.model.support.ActivityDescription;

public class PullRequestReopenData extends PullRequestChangeData {

	@Serial
	private static final long serialVersionUID = 1L;

	@Override
	public String getActivityTitle() {
		return "Reopened";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("reopened");
	}

}
