package io.onedev.server.util;

import java.util.Set;

import org.jspecify.annotations.Nullable;

public interface ContributingBranchesAware extends ProjectScopedCommitAware {

	@Nullable Set<ProjectScopedBranch> getContributingBranches();

}
