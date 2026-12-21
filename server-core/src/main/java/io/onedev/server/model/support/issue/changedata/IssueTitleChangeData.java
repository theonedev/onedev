package io.onedev.server.model.support.issue.changedata;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import io.onedev.server.model.Group;
import io.onedev.server.model.User;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.notification.ActivityDetail;

public class IssueTitleChangeData extends IssueChangeData {

	@Serial
	private static final long serialVersionUID = 1L;

	private final String oldTitle;
	
	private final String newTitle;
	
	public IssueTitleChangeData(String oldTitle, String newTitle) {
		this.oldTitle = oldTitle;
		this.newTitle = newTitle;
	}

	public String getNewTitle() {
		return newTitle;
	}
	
	@Override
	public String getActivityTitle() {
		return "Title changed";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("changed the title");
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
	public boolean affectsListing() {
		return false;
	}

	@Override
	public boolean isMinor() {
		return true;
	}

	@Override
	public ActivityDetail getActivityDetail() {
		Map<String, String> oldFieldValues = new HashMap<>();
		oldFieldValues.put("Title", oldTitle);
		Map<String, String> newFieldValues = new HashMap<>();
		newFieldValues.put("Title", newTitle);
		return ActivityDetail.compare(oldFieldValues, newFieldValues, true);
	}
	
}
