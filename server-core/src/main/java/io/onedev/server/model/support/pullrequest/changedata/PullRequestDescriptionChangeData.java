package io.onedev.server.model.support.pullrequest.changedata;

import static io.onedev.server.model.support.ActivityDescription.action;

import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.notification.ActivityDetail;

import org.jspecify.annotations.Nullable;
import java.io.Serial;
import java.util.HashMap;
import java.util.Map;

public class PullRequestDescriptionChangeData extends PullRequestChangeData {

	@Serial
	private static final long serialVersionUID = 1L;

	private final String oldDescription;
	
	private final String newDescription;
	
	public PullRequestDescriptionChangeData(@Nullable String oldDescription, @Nullable String newDescription) {
		if (oldDescription == null)
			oldDescription = "";
		this.oldDescription = oldDescription;
		if (newDescription == null)
			newDescription = "";
		this.newDescription = newDescription;
	}

	public String getOldDescription() {
		return oldDescription;
	}

	public String getNewDescription() {
		return newDescription;
	}
	
	@Override
	public String getActivityTitle() {
		return "Description changed";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("changed the description");
	}

	@Override
	public boolean isMinor() {
		return true;
	}

	@Override
	public ActivityDetail getActivityDetail() {
		Map<String, String> oldFieldValues = new HashMap<>();
		oldFieldValues.put("Description", oldDescription);
		Map<String, String> newFieldValues = new HashMap<>();
		newFieldValues.put("Description", newDescription);
		return ActivityDetail.compare(oldFieldValues, newFieldValues, true);
	}
	
}
