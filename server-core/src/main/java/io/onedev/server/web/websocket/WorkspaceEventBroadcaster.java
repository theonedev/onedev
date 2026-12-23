package io.onedev.server.web.websocket;

import static io.onedev.server.model.Workspace.getCodeCommentWorkspacesChangeObservable;
import static io.onedev.server.model.Workspace.getIssueWorkspacesChangeObservable;
import static io.onedev.server.model.Workspace.getPullRequestWorkspacesChangeObservable;

import java.util.ArrayList;
import java.util.Set;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import io.onedev.server.event.Listen;
import io.onedev.server.event.project.workspace.WorkspaceActive;
import io.onedev.server.event.project.workspace.WorkspaceCreated;
import io.onedev.server.event.project.workspace.WorkspaceDeleted;
import io.onedev.server.event.project.workspace.WorkspaceInactive;
import io.onedev.server.event.project.workspace.WorkspaceTerminalOpened;
import io.onedev.server.event.project.workspace.WorkspacesDeleted;

@Singleton
public class WorkspaceEventBroadcaster {

	@Inject
	private WebSocketService webSocketService;

	@Listen
	public void on(WorkspaceCreated event) {
		var workspace = event.getWorkspace();
		if (workspace.getIssue() != null)
			webSocketService.notifyObservableChange(getIssueWorkspacesChangeObservable(workspace.getIssue().getId()), null);
		if (workspace.getRequest() != null)
			webSocketService.notifyObservableChange(getPullRequestWorkspacesChangeObservable(workspace.getRequest().getId()), null);
		if (workspace.getCodeComment() != null)
			webSocketService.notifyObservableChange(getCodeCommentWorkspacesChangeObservable(workspace.getCodeComment().getId()), null);
	}

	@Listen
	public void on(WorkspaceDeleted event) {
		if (event.getIssueId() != null)
			webSocketService.notifyObservableChange(getIssueWorkspacesChangeObservable(event.getIssueId()), null);
		if (event.getPullRequestId() != null)
			webSocketService.notifyObservableChange(getPullRequestWorkspacesChangeObservable(event.getPullRequestId()), null);
		if (event.getCodeCommentId() != null)
			webSocketService.notifyObservableChange(getCodeCommentWorkspacesChangeObservable(event.getCodeCommentId()), null);
	}

	@Listen
	public void on(WorkspacesDeleted event) {
		var observables = new ArrayList<String>();
		for (var issueId: event.getIssueIds())
			observables.add(getIssueWorkspacesChangeObservable(issueId));
		for (var requestId: event.getPullRequestIds())
			observables.add(getPullRequestWorkspacesChangeObservable(requestId));
		for (var commentId: event.getCodeCommentIds())
			observables.add(getCodeCommentWorkspacesChangeObservable(commentId));
		if (!observables.isEmpty())
			webSocketService.notifyObservablesChange(observables, null);
	}

	@Listen
	public void on(WorkspaceTerminalOpened event) {
		webSocketService.notifyObservablesChange(Set.of(event.getWorkspace().getTerminalChangeObservable()), event.getSourcePage());
	}

	@Listen
	public void on(WorkspaceActive event) {
		webSocketService.notifyObservablesChange(Set.of(event.getWorkspace().getStatusChangeObservable()), event.getSourcePage());
	}

	@Listen
	public void on(WorkspaceInactive event) {
		webSocketService.notifyObservablesChange(Set.of(event.getWorkspace().getStatusChangeObservable()), event.getSourcePage());
	}

}
