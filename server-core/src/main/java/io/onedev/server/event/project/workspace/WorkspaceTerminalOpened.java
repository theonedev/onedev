package io.onedev.server.event.project.workspace;

import static io.onedev.server.model.support.ActivityDescription.statement;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.model.Workspace;
import io.onedev.server.model.support.ActivityDescription;

public class WorkspaceTerminalOpened extends WorkspaceEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	public WorkspaceTerminalOpened(Workspace workspace) {
		super(workspace.getUser(), new Date(), workspace);
	}

	@Override
	public String getActivityTitle() {
		return "Terminal opened";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return statement("A terminal was opened in " + getWorkspaceDescription());
	}

	@Override
	public boolean isMinor() {
		return true;
	}

}
