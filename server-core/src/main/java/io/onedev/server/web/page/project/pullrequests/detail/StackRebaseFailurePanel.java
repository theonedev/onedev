package io.onedev.server.web.page.project.pullrequests.detail;

import static io.onedev.server.web.translation.Translation._T;

import java.io.Serializable;
import java.text.MessageFormat;
import java.util.List;

import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.list.ListItem;
import org.apache.wicket.markup.html.list.ListView;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.Model;
import org.jspecify.annotations.Nullable;

import io.onedev.server.service.PullRequestService;
import io.onedev.server.service.PullRequestService.StackRebasePlan;
import io.onedev.server.service.PullRequestService.StackRebaseScope;
import io.onedev.server.web.page.project.pullrequests.detail.ResolveConflictInstructionsPanel.Branch;
import jakarta.inject.Inject;

class StackRebaseFailurePanel extends Panel {

	record BranchFailure(StackRebasePlan.Step step, int fileCount, List<String> paths,
						 boolean editable, @Nullable String advice) implements Serializable {}

	@Inject
	private PullRequestService pullRequestService;

	StackRebaseFailurePanel(String id, List<BranchFailure> failures, Long selectedRequestId, StackRebaseScope scope) {
		super(id);
		add(new ListView<BranchFailure>("branches", failures) {
			@Override
			protected void populateItem(ListItem<BranchFailure> item) {
				var branch = item.getModelObject();
				var step = branch.step();
				item.add(new Label("branch", MessageFormat.format(_T("PR #{0} ({1} onto {2})"),
						step.requestNumber().toString(), step.source(), step.target())));
				item.add(new AffectedFilesPanel("affectedFiles", Model.of(branch.fileCount()), Model.ofList(branch.paths())));
				var advice = branch.advice();
				if (!branch.editable() && advice == null)
					advice = _T("Use Git to resolve this branch locally.");
				item.add(new Label("advice", advice).setVisible(advice != null));
			}
		});

		var branches = failures.stream().filter(branch -> branch.advice() == null)
				.map(branch -> new Branch(branch.step().source(), branch.step().target())).toList();
		if (!branches.isEmpty()) {
			var allowTod = failures.stream().anyMatch(BranchFailure::editable);
			add(new ResolveConflictInstructionsPanel("instructions", pullRequestService.load(selectedRequestId),
					scope, branches, allowTod));
		} else {
			add(new WebMarkupContainer("instructions").setVisible(false));
		}
	}

}
