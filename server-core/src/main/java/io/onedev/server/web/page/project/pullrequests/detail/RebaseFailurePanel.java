package io.onedev.server.web.page.project.pullrequests.detail;

import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.Model;

import io.onedev.server.git.pullrequest.PullRequestMergeResult;
import io.onedev.server.service.PullRequestService;
import jakarta.inject.Inject;

class RebaseFailurePanel extends Panel {

	@Inject
	private PullRequestService pullRequestService;

	RebaseFailurePanel(String id, Long requestId, PullRequestMergeResult.Failure failure) {
		super(id);
		add(new AffectedFilesPanel("affectedFiles", Model.of(failure)));
		var advice = PullRequestDetailPage.getResolutionAdvice(failure.cause());
		add(new Label("resolutionAdvice", advice).setVisible(advice != null));
		if (advice == null)
			add(ResolveConflictInstructionsPanel.forRequest("instructions", () -> pullRequestService.load(requestId)));
		else
			add(new WebMarkupContainer("instructions").setVisible(false));
	}

}
