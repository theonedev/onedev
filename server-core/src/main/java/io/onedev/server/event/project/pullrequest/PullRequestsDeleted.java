package io.onedev.server.event.project.pullrequest;

import java.io.Serial;
import java.util.Collection;
import java.util.Date;
import java.util.stream.Collectors;

import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.pullrequest.PullRequestStack.Node;
import io.onedev.server.security.SecurityUtils;

public class PullRequestsDeleted extends ProjectEvent {
	
	@Serial
	private static final long serialVersionUID = 1L;
	
	private final Collection<Long> requestIds;

	private final Collection<Node> openStackNodes;
	
	public PullRequestsDeleted(Project project, Collection<PullRequest> requests) {
		super(SecurityUtils.getUser(), new Date(), project);
		requestIds = requests.stream().map(PullRequest::getId).collect(Collectors.toSet());
		openStackNodes = requests.stream().filter(it -> it.isOpen() && project.equals(it.getSourceProject()))
				.map(Node::of).collect(Collectors.toList());
	}

	public Collection<Node> getOpenStackNodes() {
		return openStackNodes;
	}

	public Collection<Long> getRequestIds() {
		return requestIds;
	}

	@Override
	public String getActivity() {
		return "pull requests deleted";
	}
	
}
