package io.onedev.server.model.support.pullrequest.changedata;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;

import io.onedev.server.OneDev;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.IssueService;
import io.onedev.server.entityreference.ReferencedFromAware;
import io.onedev.server.model.Issue;
import io.onedev.server.notification.ActivityDetail;

public class PullRequestReferencedFromIssueData 
		extends PullRequestChangeData implements ReferencedFromAware<Issue> {

	@Serial
	private static final long serialVersionUID = 1L;

	private final Long issueId;
	
	public PullRequestReferencedFromIssueData(Issue issue) {
		this.issueId = issue.getId();
	}
	
	public Long getIssueId() {
		return issueId;
	}

	@Override
	public boolean isMinor() {
		return true;
	}

	@Override
	public String getActivityTitle() {
		return "Referenced from an issue";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("referenced this pull request in an issue");
	}

	@Override
	public Issue getReferencedFrom() {
		return OneDev.getInstance(IssueService.class).get(issueId);
	}

	@Override
	public ActivityDetail getActivityDetail() {
		return ActivityDetail.referencedFrom(getReferencedFrom());
	}
	
}
