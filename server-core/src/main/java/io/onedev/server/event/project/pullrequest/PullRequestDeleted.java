package io.onedev.server.event.project.pullrequest;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.pullrequest.PullRequestStack.Node;
import org.jspecify.annotations.Nullable;
import io.onedev.server.security.SecurityUtils;

public class PullRequestDeleted extends ProjectEvent {
	
	@Serial
	private static final long serialVersionUID = 1L;
	
	private final Long requestId;

	private final Node openStackNode;
	
	public PullRequestDeleted(PullRequest request) {
		super(SecurityUtils.getUser(), new Date(), request.getProject());
		requestId = request.getId();
		openStackNode = request.isOpen() && request.getProject().equals(request.getSourceProject()) ? Node.of(request) : null;
	}

	public @Nullable Node getOpenStackNode() {
		return openStackNode;
	}

	public Long getRequestId() {
		return requestId;
	}

	@Override
	public String getActivity() {
		return "pull request deleted";
	}
	
}
