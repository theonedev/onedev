package io.onedev.server.event.project.workspace;

import static io.onedev.server.model.support.ActivityDescription.statement;

import java.io.Serial;

import io.onedev.server.model.Workspace;
import io.onedev.server.model.support.ActivityDescription;

public class WorkspaceCreated extends WorkspaceEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	public WorkspaceCreated(Workspace workspace) {
		super(workspace.getUser(), workspace.getCreateDate(), workspace);
	}

	@Override
	public String getActivityTitle() {
		return "Created";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return statement(getWorkspaceDescription() + " was created");
	}

}
