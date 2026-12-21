package io.onedev.server.event.project.workspace;

import static io.onedev.server.model.support.ActivityDescription.statement;

import java.io.Serial;

import io.onedev.server.model.Workspace;
import io.onedev.server.model.support.ActivityDescription;

public class WorkspaceActive extends WorkspaceEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	public WorkspaceActive(Workspace workspace) {
		super(workspace.getUser(), workspace.getActiveDate(), workspace);
	}

	@Override
	public String getActivityTitle() {
		return "Active";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return statement(getWorkspaceDescription() + " became active");
	}

}
