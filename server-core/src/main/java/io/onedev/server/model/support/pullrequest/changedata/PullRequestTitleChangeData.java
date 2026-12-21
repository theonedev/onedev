package io.onedev.server.model.support.pullrequest.changedata;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;
import java.util.HashMap;
import java.util.Map;

import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.notification.ActivityDetail;

public class PullRequestTitleChangeData extends PullRequestChangeData {

	@Serial
	private static final long serialVersionUID = 1L;

	private final String oldTitle;
	
	private final String newTitle;
	
	public PullRequestTitleChangeData(String oldTitle, String newTitle) {
		this.oldTitle = oldTitle;
		this.newTitle = newTitle;
	}

	public String getOldTitle() {
		return oldTitle;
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
	public ActivityDetail getActivityDetail() {
		Map<String, String> oldProperties = new HashMap<>();
		oldProperties.put("Title", oldTitle);
		Map<String, String> newProperties = new HashMap<>();
		newProperties.put("Title", newTitle);
		
		return ActivityDetail.compare(oldProperties, newProperties, true);
	}

	@Override
	public boolean isMinor() {
		return true;
	}

}