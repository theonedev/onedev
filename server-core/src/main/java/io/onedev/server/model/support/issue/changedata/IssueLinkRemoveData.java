package io.onedev.server.model.support.issue.changedata;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;

import io.onedev.server.model.support.ActivityDescription;

public class IssueLinkRemoveData extends IssueLinkChangeData {

	@Serial
	private static final long serialVersionUID = 1L;
	
	public IssueLinkRemoveData(String linkName, boolean opposite, String linkedIssueNumber) {
		super(linkName, opposite, linkedIssueNumber);
	}

	@Override
	public String getActivityTitle() {
		return "Link removed";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("removed the '" + getLinkName() + "' link to " + getLinkedIssueNumber());
	}

	@Override
	public ActivityDescription getShortActivityDescription() {
		return action("removed a link");
	}

}
