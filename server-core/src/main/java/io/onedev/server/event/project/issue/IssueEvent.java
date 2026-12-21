package io.onedev.server.event.project.issue;

import java.io.Serial;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import io.onedev.server.OneDev;
import io.onedev.server.service.IssueService;
import io.onedev.server.service.UrlService;
import io.onedev.server.event.project.ActivityEvent;
import io.onedev.server.model.Group;
import io.onedev.server.model.Issue;
import io.onedev.server.model.User;

public abstract class IssueEvent extends ActivityEvent {

	@Serial
	private static final long serialVersionUID = 1L;
	
	private final Long issueId;
	
	private final boolean sendNotifications;

	public IssueEvent(User user, Date date, Issue issue) {
		this(user, date, issue, user.getType() != User.Type.SERVICE);
	}
	
	public IssueEvent(User user, Date date, Issue issue, boolean sendNotifications) {
		super(user, date, issue.getProject());
		issueId = issue.getId();
		this.sendNotifications = sendNotifications;
	}
	
	public Issue getIssue() {
		return OneDev.getInstance(IssueService.class).load(issueId);
	}
	
	public abstract boolean affectsListing();
	
	public Map<String, Collection<User>> getNewUsers() {
		return new HashMap<>();
	}
	
	public Map<String, Group> getNewGroups() {
		return new HashMap<>();
	}
	
	@Override
	public String getLockName() {
		return Issue.getSerialLockName(issueId);
	}
	
	@Override
	public String getUrl() {
		return OneDev.getInstance(UrlService.class).urlFor(getIssue(), true);
	}

	public boolean isSendNotifications() {
		return sendNotifications;
	}
}
