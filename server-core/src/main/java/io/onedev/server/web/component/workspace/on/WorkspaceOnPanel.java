package io.onedev.server.web.component.workspace.on;

import org.apache.wicket.markup.html.link.BookmarkablePageLink;
import org.apache.wicket.markup.html.link.ExternalLink;
import org.apache.wicket.markup.html.panel.GenericPanel;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.Model;
import org.eclipse.jgit.lib.ObjectId;

import jakarta.inject.Inject;

import io.onedev.server.model.Workspace;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.ProjectAndBranch;
import io.onedev.server.web.component.branch.BranchLink;
import io.onedev.server.web.component.commit.CommitLink;
import io.onedev.server.web.component.referencetooltip.ReferenceTooltipBehavior;
import io.onedev.server.web.page.project.issues.detail.IssueActivitiesPage;
import io.onedev.server.web.page.project.pullrequests.detail.activities.PullRequestActivitiesPage;

public class WorkspaceOnPanel extends GenericPanel<Workspace> {

	@Inject
	private UrlService urlService;

	public WorkspaceOnPanel(String id, IModel<Workspace> model) {
		super(id, model);
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();

		var workspace = getModelObject();
		if (workspace.getIssue() != null) {
			add(new BookmarkablePageLink<Void>("link", IssueActivitiesPage.class,
					IssueActivitiesPage.paramsOf(workspace.getIssue()))
					.setBody(Model.of(workspace.getOnDescription()))
					.add(new ReferenceTooltipBehavior(workspace.getIssue().getReference())));
		} else if (workspace.getRequest() != null) {
			add(new BookmarkablePageLink<Void>("link", PullRequestActivitiesPage.class,
					PullRequestActivitiesPage.paramsOf(workspace.getRequest()))
					.setBody(Model.of(workspace.getOnDescription()))
					.add(new ReferenceTooltipBehavior(workspace.getRequest().getReference())));
		} else if (workspace.getCodeComment() != null) {
			add(new ExternalLink("link", urlService.urlFor(workspace.getCodeComment(), false), workspace.getOnDescription()));
		} else if (workspace.getBranch() != null) {
			add(new BranchLink("link", new ProjectAndBranch(workspace.getProject(), workspace.getBranch())) {

				@Override
				public IModel<?> getBody() {
					return Model.of(workspace.getOnDescription());
				}

			});
		} else {
			add(new CommitLink("link", workspace.getProject(), ObjectId.fromString(workspace.getCommitHash())) {

				@Override
				public IModel<?> getBody() {
					return Model.of(workspace.getOnDescription());
				}

			});
		}
	}

}
