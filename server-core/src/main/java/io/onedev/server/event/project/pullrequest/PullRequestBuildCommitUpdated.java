package io.onedev.server.event.project.pullrequest;

import static io.onedev.server.model.support.ActivityDescription.statement;

import java.io.Serial;
import java.util.Date;
import java.util.Set;

import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.util.ContributingBranchesAware;
import io.onedev.server.util.ProjectScopedBranch;
import io.onedev.server.util.ProjectScopedCommit;

public class PullRequestBuildCommitUpdated extends PullRequestEvent implements ContributingBranchesAware {
	
	@Serial
	private static final long serialVersionUID = 1L;

	private final ObjectId commitId;

	private final Set<ProjectScopedBranch> contributingBranches;

	public PullRequestBuildCommitUpdated(PullRequest request) {
		super(null, new Date(), request);
		contributingBranches = request.getBuildCommitContributingBranches();
		String hash = request.getBuildCommitHash();
		commitId = hash != null ? ObjectId.fromString(hash) : ObjectId.zeroId();
	}

	@Override
	public @Nullable Set<ProjectScopedBranch> getContributingBranches() {
		return contributingBranches;
	}

	@Override
	public String getActivityTitle() {
		return "Build commit updated";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return statement("The build commit was updated");
	}

	@Override
	public boolean isMinor() {
		return true;
	}

	@Override
	public ProjectScopedCommit getProjectScopedCommit() {
		return new ProjectScopedCommit(getProject(), commitId);
	}

}
