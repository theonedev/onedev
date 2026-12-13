package io.onedev.server.event.project.build;

import java.io.Serial;
import java.util.Date;
import java.util.Set;

import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import io.onedev.server.OneDev;
import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.model.Build;
import io.onedev.server.model.User;
import io.onedev.server.service.BuildService;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.ContributingBranchesAware;
import io.onedev.server.util.ProjectScopedBranch;
import io.onedev.server.util.ProjectScopedCommit;

public abstract class BuildEvent extends ProjectEvent implements ContributingBranchesAware {

	@Serial
	private static final long serialVersionUID = 1L;
	
	private Long buildId;
	
	public BuildEvent(@Nullable User user, Date date, Build build) {
		super(user, date, build.getProject());
		buildId = build.getId();
	}

	public Build getBuild() {
		return OneDev.getInstance(BuildService.class).load(buildId);
	}

	@Override
	public ProjectScopedCommit getProjectScopedCommit() {
		Build build = getBuild();
		return new ProjectScopedCommit(build.getProject(), ObjectId.fromString(build.getCommitHash()));
	}

	@Override
	public @Nullable Set<ProjectScopedBranch> getContributingBranches() {
		return getBuild().getContributingBranches();
	}

	@Override
	public String getActivity() {
		return getBuild().getStatus().toString();
	}

	@Override
	public String getLockName() {
		return Build.getSerialLockName(buildId);
	}

	@Override
	public String getUrl() {
		return OneDev.getInstance(UrlService.class).urlFor(getBuild(), true);
	}
	
}
