package io.onedev.server.model.support.pullrequest.changedata;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;

import io.onedev.server.model.support.ActivityDescription;

public class PullRequestAutoMergeChangeData extends PullRequestChangeData {

	@Serial
	private static final long serialVersionUID = 1L;

	private final boolean enabled;
	
	public PullRequestAutoMergeChangeData(boolean enabled) {
		this.enabled = enabled;
	}
	
	public boolean isEnabled() {
		return enabled;
	}

	@Override
	public String getActivityTitle() {
		return enabled ? "Auto-merge enabled" : "Auto-merge disabled";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action(enabled ? "enabled auto-merge" : "disabled auto-merge");
	}
	
}
