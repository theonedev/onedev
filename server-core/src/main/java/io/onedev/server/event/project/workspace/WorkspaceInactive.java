package io.onedev.server.event.project.workspace;

import static io.onedev.server.model.support.ActivityDescription.statement;

import java.io.Serial;

import io.onedev.server.model.Workspace;
import io.onedev.server.model.support.ActivityDescription;

public class WorkspaceInactive extends WorkspaceEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	public WorkspaceInactive(Workspace workspace) {
		super(workspace.getUser(), workspace.getInactiveDate(), workspace);
	}

	@Override
	public String getActivityTitle() {
		return "Inactive";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return statement(getWorkspaceDescription() + " became inactive");
	}

}
