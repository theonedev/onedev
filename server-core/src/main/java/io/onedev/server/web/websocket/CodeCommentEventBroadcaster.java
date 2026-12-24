package io.onedev.server.web.websocket;

import io.onedev.server.event.Listen;
import io.onedev.server.event.project.codecomment.CodeCommentEdited;
import io.onedev.server.event.project.codecomment.CodeCommentReplyCreated;
import io.onedev.server.event.project.codecomment.CodeCommentStatusChanged;
import io.onedev.server.event.project.codecomment.DraftCodeCommentSaved;
import io.onedev.server.event.project.pullrequest.PullRequestCodeCommentDraftsPublished;
import io.onedev.server.model.CodeComment;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

@Singleton
public class CodeCommentEventBroadcaster {

	@Inject
	private WebSocketService webSocketService;

	@Listen
	public void on(CodeCommentEdited event) {
		webSocketService.notifyObservableChange(CodeComment.getTitleChangeObservable(event.getComment().getId()),
				event.getSourcePage());
	}

	@Listen
	public void on(CodeCommentStatusChanged event) {
		var observables = event.getCommentIds().stream().map(CodeComment::getChangeObservable).toList();
		webSocketService.notifyObservablesChange(observables, event.getSourcePage());
	}

	@Listen
	public void on(CodeCommentReplyCreated event) {
		webSocketService.notifyObservableChange(CodeComment.getChangeObservable(event.getComment().getId()),
				event.getSourcePage());
	}

	@Listen
	public void on(DraftCodeCommentSaved event) {
		webSocketService.notifyObservableChange(CodeComment.getChangeObservable(event.getCommentId()), event.getSourcePage());
	}

	@Listen
	public void on(PullRequestCodeCommentDraftsPublished event) {
		var observables = event.getThreadIds().stream().map(CodeComment::getChangeObservable).toList();
		webSocketService.notifyObservablesChange(observables, event.getSourcePage());
	}
}
