package io.onedev.server.model.support.issue.changedata;

import static io.onedev.server.model.support.ActivityDescription.action;

import io.onedev.server.OneDev;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.SettingService;
import io.onedev.server.model.Group;
import io.onedev.server.model.User;
import io.onedev.server.notification.ActivityDetail;

import java.io.Serial;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

public class IssueTotalEstimatedTimeChangeData extends IssueChangeData {

	@Serial
	private static final long serialVersionUID = 1L;

	private final int oldValue;
	
	private final int newValue;
	
	public IssueTotalEstimatedTimeChangeData(int oldValue, int newValue) {
		this.oldValue = oldValue;
		this.newValue = newValue;
	}
	
	@Override
	public String getActivityTitle() {
		return "Total estimated time changed";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("changed the total estimated time");
	}

	@Override
	public Map<String, Collection<User>> getNewUsers() {
		return new HashMap<>();
	}

	@Override
	public Map<String, Group> getNewGroups() {
		return new HashMap<>();
	}

	@Override
	public boolean isMinor() {
		return true;
	}

	@Override
	public boolean affectsListing() {
		return false;
	}

	@Override
	public ActivityDetail getActivityDetail() {
		var timeTrackingSetting = OneDev.getInstance(SettingService.class).getIssueSetting().getTimeTrackingSetting();
		Map<String, String> oldFieldValues = new HashMap<>();
		oldFieldValues.put("Total Estimated Time", timeTrackingSetting.formatWorkingPeriod(oldValue, true));
		Map<String, String> newFieldValues = new HashMap<>();
		newFieldValues.put("Total Estimated Time", timeTrackingSetting.formatWorkingPeriod(newValue, true));
		return ActivityDetail.compare(oldFieldValues, newFieldValues, true);
	}
	
}
