package io.onedev.server.web.component.workspace;

import static io.onedev.server.web.translation.Translation._T;

import jakarta.inject.Inject;

import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.markup.ComponentTag;
import org.apache.wicket.model.LoadableDetachableModel;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import io.onedev.server.model.CodeComment;
import io.onedev.server.model.Issue;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.workspace.spec.WorkspaceSpec;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.web.component.floating.FloatingPanel;
import io.onedev.server.web.component.issue.branch.CreateIssueBranchPanel;
import io.onedev.server.web.component.modal.ModalPanel;
import io.onedev.server.web.page.project.workspaces.detail.WorkspaceDefaultPage;
import io.onedev.server.workspace.WorkspaceService;

public abstract class CreateWorkspaceLink extends AjaxLink<Void> {

	@Inject
	private WorkspaceService workspaceService;

	public CreateWorkspaceLink(String componentId) {
		super(componentId);
	}

	protected abstract Project getProject();

	@Nullable
	protected abstract String getBranch();

	protected abstract ObjectId getCommitId();

	protected abstract WorkspaceSpec getSpec();

	@Nullable
	protected Issue getIssue() {
		return null;
	}

	@Nullable
	protected PullRequest getPullRequest() {
		return null;
	}

	@Nullable
	protected CodeComment getCodeComment() {
		return null;
	}

	@Override
	public void onClick(AjaxRequestTarget target) {
		if (getIssue() != null && getBranch() == null) {
			findParent(FloatingPanel.class).close();
			new ModalPanel(target) {

				@Override
				protected Component newContent(String id) {
					var issueModel = LoadableDetachableModel.of(CreateWorkspaceLink.this::getIssue);
					return new CreateIssueBranchPanel(id, this, issueModel, _T("Create Issue Branch First")) {

						@Override
						protected void onBranchCreated(AjaxRequestTarget target, String branch) {
							createWorkspace();
						}

					};
				}

			};
		} else {
			createWorkspace();
		}
	}

	private void createWorkspace() {
		var workspace = workspaceService.create(SecurityUtils.getUser(), getProject(),
				getIssue(), getPullRequest(), getCodeComment(), getCommitId(), getBranch(), getSpec().getName());
		setResponsePage(WorkspaceDefaultPage.class, WorkspaceDefaultPage.paramsOf(workspace));
	}

	@Override
	protected void onConfigure() {
		super.onConfigure();
		setVisible(getProject().canCreateWorkspace(SecurityUtils.getSubject()));
		var issue = getIssue();
		setEnabled(issue == null || issue.getBranch() != null || CreateIssueBranchPanel.canCreateBranch(issue));
	}

	@Override
	protected void onComponentTag(ComponentTag tag) {
		super.onComponentTag(tag);
		if (!isEnabled()) {
			tag.append("class", "disabled", " ");
			tag.put("data-tippy-content",
					_T("Creating a workspace requires an issue branch, but you do not have permission to create one."));
		}
	}

}
