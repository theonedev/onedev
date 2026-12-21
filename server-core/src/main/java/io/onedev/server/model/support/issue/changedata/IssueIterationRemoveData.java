package io.onedev.server.model.support.issue.changedata;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import io.onedev.server.model.Group;
import io.onedev.server.model.User;
import io.onedev.server.model.support.ActivityDescription;

public class IssueIterationRemoveData extends IssueChangeData {

	@Serial
	private static final long serialVersionUID = 1L;

	private final String iteration;
	
	public IssueIterationRemoveData(String iteration) {
		this.iteration = iteration;
	}
	
	@Override
	public String getActivityTitle() {
		return "Iteration removed";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("removed this issue from iteration '" + iteration + "'");
	}

	@Override
	public ActivityDescription getShortActivityDescription() {
		return action("removed an iteration");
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
		return true;
	}

}
