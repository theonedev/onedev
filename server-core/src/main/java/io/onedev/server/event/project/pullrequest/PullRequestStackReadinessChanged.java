package io.onedev.server.event.project.pullrequest;

import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.model.Project;

import java.io.Serial;
import java.util.Date;
import java.util.Set;

public class PullRequestStackReadinessChanged extends ProjectEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	private final Set<Long> requestIds;

	public PullRequestStackReadinessChanged(Project project, Set<Long> requestIds) {
		super(null, new Date(), project);
		this.requestIds = Set.copyOf(requestIds);
	}

	public Set<Long> getRequestIds() {
		return requestIds;
	}

	@Override
	public String getActivity() {
		return "pull request stack readiness changed";
	}

	@Override
	public boolean isMinor() {
		return true;
	}
}
