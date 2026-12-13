package io.onedev.server.web.page.project.pullrequests.detail;

import static io.onedev.server.web.translation.Translation._T;
import static org.unbescape.html.HtmlEscape.escapeHtml5;

import java.text.MessageFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.html.list.ListItem;
import org.apache.wicket.markup.html.list.ListView;
import org.apache.wicket.markup.html.panel.Fragment;
import org.apache.wicket.markup.html.panel.GenericPanel;
import org.apache.wicket.model.IModel;

import io.onedev.commons.utils.TaskLogger;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.pullrequest.PullRequestStack;
import io.onedev.server.model.support.pullrequest.PullRequestStack.Node;
import io.onedev.server.model.support.pullrequest.PullRequestStack.StackError;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.service.PullRequestService.StackRebasePlan;
import io.onedev.server.util.ProjectAndBranch;
import io.onedev.server.web.component.branch.BranchLink;
import io.onedev.server.web.component.floating.FloatingPanel;
import io.onedev.server.web.component.icontitle.IconTitle;
import io.onedev.server.web.component.link.ViewStateAwarePageLink;
import io.onedev.server.web.component.modal.confirm.ConfirmModalPanel;
import io.onedev.server.web.component.taskbutton.TaskButton;
import io.onedev.server.web.component.taskbutton.TaskResult;
import io.onedev.server.web.component.taskbutton.TaskResult.PlainMessage;
import io.onedev.server.web.page.project.pullrequests.detail.activities.PullRequestActivitiesPage;
import jakarta.inject.Inject;

class PullRequestStackPanel extends GenericPanel<PullRequest> {

	@Inject
	private PullRequestService pullRequestService;

	private final FloatingPanel dropdown;

	PullRequestStackPanel(String id, FloatingPanel dropdown, IModel<PullRequest> requestModel) {
		super(id, requestModel);
		this.dropdown = dropdown;
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		var stack = pullRequestService.getStack(getModelObject());
		add(new IconTitle("title",
				stack.hasErrors() ? "warning" : "stack",
				stack.hasErrors() ? _T("Invalid Pull Request Stack") : _T("Pull Request Stack"),
				stack.hasErrors() ? IconTitle.Style.WARNING : IconTitle.Style.INFO));

		var rebaseForm = new Form<Void>("rebaseForm");
		rebaseForm.add(newRebaseButton("rebase"));
		rebaseForm.setVisible(false);
		add(rebaseForm);

		if (stack.hasErrors()) {
			var error = new Fragment("content", "errorFrag", this);
			error.add(new ListView<StackError>("errors", stack.errors()) {
				@Override
				protected void populateItem(ListItem<StackError> item) {
					var error = item.getModelObject();
					item.add(new Label("message", error.message()));
					item.add(new ListView<String>("requests", error.requests()) {
						@Override
						protected void populateItem(ListItem<String> request) {
							request.add(new Label("request", request.getModel()));
						}
					});
				}
			});
			add(error);
		} else if (!stack.isStacked()) {
			add(new Label("content", _T("This pull request is no longer part of a stack")).add(
					AttributeAppender.append("class", "text-muted")));
		} else {
			var project = getModelObject().getProject();
			var outdatedBranches = pullRequestService.planStackRebase(getModelObject()).steps().stream()
					.map(step -> step.source()).collect(Collectors.toSet());
			rebaseForm.setVisible(SecurityUtils.canWorkOnProject(project) && SecurityUtils.canWriteCode(project)
					&& !outdatedBranches.isEmpty());
			add(newTree(stack, outdatedBranches));
		}
	}

	private Component newTree(PullRequestStack stack, Set<String> outdatedBranches) {
		var project = getModelObject().getProject();
		var tree = new Fragment("content", "treeFrag", this);
		tree.add(new BranchLink("trunk", new ProjectAndBranch(project, stack.trunk())));

		var branches = stack.members().stream().collect(Collectors.groupingBy(Node::target));
		tree.add(newRows("rows", stack.trunk(), branches, outdatedBranches));
		return tree;
	}

	private TaskButton newRebaseButton(String id) {
		return new TaskButton(id) {

			private StackRebasePlan plan;

			@Override
			protected boolean isCancellable() {
				return false;
			}

			@Override
			protected void onSubmit(AjaxRequestTarget target) {
				plan = pullRequestService.planStackRebase(PullRequestStackPanel.this.getModelObject());
				dropdown.close();
				if (plan.steps().isEmpty()) {
					getSession().warn(_T("There are no stack branches to rebase"));
					return;
				}
				new ConfirmModalPanel(target) {
					@Override
					protected void onConfirm(AjaxRequestTarget target) {
						submitTask(target);
					}

					@Override
					protected String getConfirmInput() {
						return null;
					}

					@Override
					protected String getConfirmMessage() {
						var pairs = plan.steps().stream()
								.map(step -> "<li>" + escapeHtml5(MessageFormat.format(_T("{0} onto {1}"),
										step.source(), step.target())) + "</li>")
								.collect(Collectors.joining());
						return escapeHtml5(_T("Rebase these branches in order?"))
								+ "<ol class='mt-3 mb-0'>" + pairs + "</ol>";
					}
				};
			}

			@Override
			protected String getTitle() {
				return _T("Rebase stack");
			}

			@Override
			protected TaskResult runTask(TaskLogger logger) {
				var errors = pullRequestService.rebaseStack(SecurityUtils.getSubject(), plan, logger);
				errors.forEach(logger::warning);
				return new TaskResult(errors.isEmpty(), new PlainMessage(errors.isEmpty()
						? _T("Stack branches rebased") : _T("Some stack branches could not be rebased")));
			}
		};
	}

	private Component newRows(String id, String branch, Map<String, List<Node>> branches, Set<String> outdatedBranches) {
		var fragment = new Fragment(id, "rowsFrag", this);
		var rows = branches.getOrDefault(branch, List.of());
		fragment.setVisible(!rows.isEmpty());
		fragment.add(new ListView<Node>("branches", rows) {
			@Override
			protected void populateItem(ListItem<Node> item) {
				var node = item.getModelObject();
				var request = PullRequestStackPanel.this.getModelObject();
				boolean current = node.id().equals(request.getId());
				var rowContent = new WebMarkupContainer("row");
				if (current)
					rowContent.add(AttributeAppender.append("class", "current"));
				var project = request.getProject();
				rowContent.add(new BranchLink("branch", new ProjectAndBranch(project, node.source())));
				rowContent.add(new WebMarkupContainer("outdated").setVisible(outdatedBranches.contains(node.source())));
				var number = "#" + node.number();
				rowContent.add(new Label("title", node.title()));
				rowContent.add(new Label("number", number));
				var link = new ViewStateAwarePageLink<Void>("request", PullRequestActivitiesPage.class,
						PullRequestDetailPage.paramsOf(project, node.number()));
				link.add(AttributeAppender.replace("aria-label", node.title() + " " + number));
				if (current)
					link.add(AttributeAppender.replace("aria-current", "page"));
				rowContent.add(link);
				item.add(rowContent);
				item.add(newRows("children", node.source(), branches, outdatedBranches));
			}
		});
		return fragment;
	}

}
