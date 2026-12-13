package io.onedev.server.web.page.project.pullrequests;

import static io.onedev.server.web.translation.Translation._T;
import static org.unbescape.html.HtmlEscape.escapeHtml5;

import java.text.MessageFormat;

import jakarta.inject.Inject;
import jakarta.persistence.EntityNotFoundException;

import org.apache.wicket.Component;
import org.apache.wicket.Session;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.markup.ComponentTag;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.link.BookmarkablePageLink;
import org.apache.wicket.markup.html.link.Link;
import org.apache.wicket.markup.html.panel.Fragment;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.LoadableDetachableModel;
import org.apache.wicket.model.Model;
import org.apache.wicket.request.cycle.IRequestCycleListener;
import org.apache.wicket.request.cycle.RequestCycle;
import org.apache.wicket.request.flow.RedirectToUrlException;
import org.apache.wicket.request.mapper.parameter.PageParameters;

import com.google.common.base.Preconditions;

import io.onedev.server.OneDev;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.web.WebSession;
import io.onedev.server.web.component.link.ViewStateAwarePageLink;
import io.onedev.server.web.component.markdown.MarkdownViewer;
import io.onedev.server.web.page.project.ProjectPage;
import io.onedev.server.web.page.project.overview.ProjectOverviewPage;
import io.onedev.server.web.util.ConfirmClickModifier;
import io.onedev.server.xodus.VisitInfoService;

public class InvalidPullRequestPage extends ProjectPage {

	public static final String PARAM_REQUEST = "request";

	@Inject
	private VisitInfoService visitInfoService;
	
	private IModel<PullRequest> requestModel;
	
	public InvalidPullRequestPage(PageParameters params) {
		super(params);
		
		requestModel = new LoadableDetachableModel<PullRequest>() {

			@Override
			protected PullRequest load() {
				Long requestNumber = params.get(PARAM_REQUEST).toLong();
				PullRequest request = OneDev.getInstance(PullRequestService.class).find(getProject(), requestNumber);
				if (request == null)
					throw new EntityNotFoundException("Unable to find pull request #" + requestNumber + " in project " + getProject());
				Preconditions.checkState(request.isCommitsMissing() || request.getComparisonBase(false) == null);
				return request;
			}

		};
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		
		var request = getPullRequest();
		if (request.isCommitsMissing()) {
			add(new Label("reason", _T("Commits missing in repository")));
		} else {
			add(new Label("reason", _T("History of target branch and source branch are unrelated")));
		}

		add(new Label("requestBranches", escapeHtml5(request.getTargetBranch()) + " &larr; " + escapeHtml5(request.getSourceBranch())).setEscapeModelStrings(false));
		if (request.getDescription() != null) {
			add(new Label("requestTitle", request.getTitle()).add(AttributeAppender.append("class", "mb-4")));
			add(new MarkdownViewer("requestDescription", Model.of(request.getDescription()), null));
		} else {
			add(new Label("requestTitle", request.getTitle()));
			add(new WebMarkupContainer("requestDescription").setVisible(false));
		}
		
		add(new Link<Void>("delete") {

			@Override
			public void onClick() {
				OneDev.getInstance(PullRequestService.class).delete(getPullRequest());
				
				Session.get().success(MessageFormat.format(_T("Pull request {0} deleted"), getPullRequest().getReference().toString(getPullRequest().getProject())));
				
				String redirectUrlAfterDelete = WebSession.get().getRedirectUrlAfterDelete(PullRequest.class);
				if (redirectUrlAfterDelete != null)
					throw new RedirectToUrlException(redirectUrlAfterDelete);
				else
					setResponsePage(ProjectPullRequestsPage.class, ProjectPullRequestsPage.paramsOf(getProject()));
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(SecurityUtils.canManageProject(getPullRequest().getTargetProject()));
				setEnabled(getPullRequest().getWorkspaces().size() == 0);
			}

			@Override
			protected void onComponentTag(ComponentTag tag) {
				super.onComponentTag(tag);
				configure();
				if (!isEnabled()) {
					tag.append("class", "disabled", " ");
					tag.put("data-tippy-content", _T("Cannot delete pull request as it has workspaces"));
				}
			}
			
		}.add(new ConfirmClickModifier(MessageFormat.format(_T("Do you really want to delete pull request #{0}?"), String.valueOf(getPullRequest().getNumber())))));

		RequestCycle.get().getListeners().add(new IRequestCycleListener() {
			@Override
			public void onEndRequest(RequestCycle cycle) {
				var user = SecurityUtils.getAuthUser();
				if (user != null)
					visitInfoService.visitPullRequest(user, getPullRequest());
			}
		});
	}

	public static PageParameters paramsOf(PullRequest request) {
		PageParameters params = ProjectPage.paramsOf(request.getTarget().getProject());
		params.add(PARAM_REQUEST, request.getNumber());
		return params;
	}
	
	private PullRequest getPullRequest() {
		return requestModel.getObject();
	}
	
	@Override
	protected void onDetach() {
		requestModel.detach();
		super.onDetach();
	}

	@Override
	protected boolean isPermitted() {
		return SecurityUtils.canReadCode(getProject());
	}
	
	@Override
	protected Component newProjectTitle(String componentId) {
		Fragment fragment = new Fragment(componentId, "projectTitleFrag", this);
		fragment.add(new BookmarkablePageLink<Void>("pullRequests", ProjectPullRequestsPage.class, 
				ProjectPullRequestsPage.paramsOf(getProject())));
		fragment.add(new Label("pullRequestNumber", "#" + getPullRequest().getNumber()));
		return fragment;
	}

	@Override
	protected BookmarkablePageLink<Void> navToProject(String componentId, Project project) {
		if (project.isCodeManagement() && SecurityUtils.canReadCode(project)) 
			return new ViewStateAwarePageLink<Void>(componentId, ProjectPullRequestsPage.class, ProjectPullRequestsPage.paramsOf(project, 0));
		else
			return new ViewStateAwarePageLink<Void>(componentId, ProjectOverviewPage.class, ProjectOverviewPage.paramsOf(project.getId()));
	}
	
}
