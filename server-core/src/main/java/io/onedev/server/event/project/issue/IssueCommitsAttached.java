package io.onedev.server.event.project.issue;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.OneDev;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.UserService;
import io.onedev.server.model.Issue;

public class IssueCommitsAttached extends IssueEvent {

	@Serial
	private static final long serialVersionUID = 1L;
	
	public IssueCommitsAttached(Issue issue) {
		super(OneDev.getInstance(UserService.class).getSystem(), new Date(), issue);
	}

	@Override
	public boolean affectsListing() {
		return false;
	}
	
	@Override
	public String getActivityTitle() {
		return "Commits attached";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("attached commits to this issue");
	}

	@Override
	public boolean isMinor() {
		return true;
	}
	
}
