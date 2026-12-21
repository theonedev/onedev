package io.onedev.server.event.project.workspace;

import static io.onedev.server.model.support.ActivityDescription.statement;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.model.Workspace;
import io.onedev.server.model.support.ActivityDescription;

public class WorkspacePending extends WorkspaceEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	public WorkspacePending(Workspace workspace) {
		super(workspace.getUser(), new Date(), workspace);
	}

	@Override
	public String getActivityTitle() {
		return "Pending";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return statement(getWorkspaceDescription() + " is pending");
	}

}
