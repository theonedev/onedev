package io.onedev.server.model.support.issue.changedata;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;

import io.onedev.server.model.support.ActivityDescription;

public class IssueLinkAddData extends IssueLinkChangeData {

	@Serial
	private static final long serialVersionUID = 1L;
	
	public IssueLinkAddData(String linkName, boolean opposite, String linkedIssueNumber) {
		super(linkName, opposite, linkedIssueNumber);
	}

	@Override
	public String getActivityTitle() {
		return "Link added";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("added the '" + getLinkName() + "' link to " + getLinkedIssueNumber());
	}

	@Override
	public ActivityDescription getShortActivityDescription() {
		return action("added a link");
	}

}
