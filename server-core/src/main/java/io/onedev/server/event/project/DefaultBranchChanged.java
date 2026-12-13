package io.onedev.server.event.project;

import java.io.Serial;
import java.util.Date;
import org.jspecify.annotations.Nullable;

import io.onedev.server.model.Project;
import io.onedev.server.util.ProjectScopedCommitAware;
import io.onedev.server.util.ProjectScopedCommit;

public class DefaultBranchChanged extends ProjectEvent implements ProjectScopedCommitAware {
	
	@Serial
	private static final long serialVersionUID = 1L;

	private final String defaultBranch;

	private final String previousDefaultBranch;
	
	public DefaultBranchChanged(Project project, String defaultBranch) {
		this(project, defaultBranch, null);
	}

	public DefaultBranchChanged(Project project, String defaultBranch, @Nullable String previousDefaultBranch) {
		super(null, new Date(), project);
		this.defaultBranch = defaultBranch;
		this.previousDefaultBranch = previousDefaultBranch;
	}

	@Nullable
	public String getPreviousDefaultBranch() {
		return previousDefaultBranch;
	}

	public String getDefaultBranch() {
		return defaultBranch;
	}

	@Override
	public String getActivity() {
		return "Default branch changed";
	}

	@Override
	public ProjectScopedCommit getProjectScopedCommit() {
		return new ProjectScopedCommit(getProject(), getProject().getObjectId(defaultBranch, true));
	}

}
