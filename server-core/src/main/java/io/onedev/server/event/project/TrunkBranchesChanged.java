package io.onedev.server.event.project;

import java.io.Serial;
import java.util.Date;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.onedev.server.model.Project;
import io.onedev.server.model.User;

public class TrunkBranchesChanged extends ProjectEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	private final Set<String> previousTrunkBranches;

	public TrunkBranchesChanged(@Nullable User user, Project project, Set<String> previousTrunkBranches) {
		super(user, new Date(), project);
		this.previousTrunkBranches = Set.copyOf(previousTrunkBranches);
	}

	public Set<String> getPreviousTrunkBranches() {
		return previousTrunkBranches;
	}

	@Override
	public String getActivity() {
		return "Pull request trunk branches changed";
	}

	@Override
	public boolean isMinor() {
		return true;
	}

}
