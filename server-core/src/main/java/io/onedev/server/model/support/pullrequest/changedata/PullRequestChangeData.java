package io.onedev.server.model.support.pullrequest.changedata;

import java.io.Serial;
import java.io.Serializable;

import org.jspecify.annotations.Nullable;

import io.onedev.server.model.support.Activity;
import io.onedev.server.notification.ActivityDetail;

public abstract class PullRequestChangeData implements Activity, Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

	public boolean isMinor() {
		return false;
	}
	
	@Nullable
	public ActivityDetail getActivityDetail() {
		return null;
	}
	
}
