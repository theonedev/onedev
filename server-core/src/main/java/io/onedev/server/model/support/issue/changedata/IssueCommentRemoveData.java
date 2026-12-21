package io.onedev.server.model.support.issue.changedata;

import static io.onedev.server.model.support.ActivityDescription.action;

import io.onedev.server.model.Group;
import io.onedev.server.model.User;
import io.onedev.server.model.support.ActivityDescription;

import java.io.Serial;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

public class IssueCommentRemoveData extends IssueChangeData {

	@Serial
	private static final long serialVersionUID = 1L;
	
	@Override
	public String getActivityTitle() {
		return "Comment removed";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("removed a comment");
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

}
