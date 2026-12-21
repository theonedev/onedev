package io.onedev.server.model.support.pullrequest.changedata;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;

import io.onedev.server.OneDev;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.entityreference.ReferencedFromAware;
import io.onedev.server.model.PullRequest;
import io.onedev.server.notification.ActivityDetail;

public class PullRequestReferencedFromPullRequestData 
		extends PullRequestChangeData implements ReferencedFromAware<PullRequest> {

	@Serial
	private static final long serialVersionUID = 1L;

	private final Long requestId;
	
	public PullRequestReferencedFromPullRequestData(PullRequest request) {
		this.requestId = request.getId();
	}
	
	public Long getRequestId() {
		return requestId;
	}

	@Override
	public boolean isMinor() {
		return true;
	}
	
	@Override
	public String getActivityTitle() {
		return "Referenced from another pull request";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("referenced this pull request in another pull request");
	}

	@Override
	public PullRequest getReferencedFrom() {
		return OneDev.getInstance(PullRequestService.class).get(requestId);
	}

	@Override
	public ActivityDetail getActivityDetail() {
		return ActivityDetail.referencedFrom(getReferencedFrom());
	}
	
}
