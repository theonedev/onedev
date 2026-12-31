package io.onedev.server.web.page.project.pullrequests.detail;

import static io.onedev.server.web.translation.Translation._T;
import static org.unbescape.html.HtmlEscape.escapeHtml5;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.lang3.EnumUtils;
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
import io.onedev.server.git.pullrequest.PullRequestMergeResult;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.pullrequest.PullRequestStack;
import io.onedev.server.model.support.pullrequest.PullRequestStack.Node;
import io.onedev.server.model.support.pullrequest.PullRequestStack.StackError;
import io.onedev.server.persistence.SessionService;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.service.PullRequestService.StackRebasePlan;
import io.onedev.server.service.PullRequestService.StackRebaseScope;
import io.onedev.server.util.ProjectAndBranch;
import io.onedev.server.web.component.branch.BranchLink;
import io.onedev.server.web.component.floating.AlignPlacement;
import io.onedev.server.web.component.floating.FloatingPanel;
import io.onedev.server.web.component.icontitle.IconTitle;
import io.onedev.server.web.component.link.DropdownLink;
import io.onedev.server.web.component.link.ViewStateAwarePageLink;
import io.onedev.server.web.component.modal.confirm.ConfirmModalPanel;
import io.onedev.server.web.component.taskbutton.TaskButton;
import io.onedev.server.web.component.taskbutton.TaskResult;
import io.onedev.server.web.page.project.pullrequests.detail.StackRebaseFailurePanel.BranchFailure;
import io.onedev.server.web.page.project.pullrequests.detail.activities.PullRequestActivitiesPage;
import jakarta.inject.Inject;

class PullRequestStackPanel extends GenericPanel<PullRequest> {

	@Inject
	private PullRequestService pullRequestService;

	@Inject
	private SessionService sessionService;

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

		if (stack.hasErrors()) {
			var error = new Fragment("content", "errorFrag", this);
			error.add(new ListView<StackError>("errors", stack.errors()) {
				@Override
				protected void populateItem(ListItem<StackError> item) {
					var error = item.getModelObject();
					item.add(new Label("message", error.message()));
					item.add(new ListView<String>("requests", error.requestDescriptions()) {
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
			add(newStackTree(stack));
		}
	}

	private Component newStackTree(PullRequestStack stack) {
		var request = getModelObject();
		var project = request.getProject();
		var plan = pullRequestService.planStackRebase(request, StackRebaseScope.ENTIRE_STACK);
		var childrenByTarget = stack.members().stream().collect(Collectors.groupingBy(Node::target));
		var scopesByRequestId = new HashMap<Long, Set<StackRebaseScope>>();
		if (!plan.steps().isEmpty() && SecurityUtils.canWriteCode(project)) {
			var rootId = stack.path().get(0).id();
			// A whole-stack step means this PR or one of its parents needs rebasing.
			for (var step : plan.steps()) {
				var enabledScopes = EnumSet.noneOf(StackRebaseScope.class);
				if (plan.outdatedRequestIds().contains(step.requestId()))
					enabledScopes.add(StackRebaseScope.SINGLE);
				if (!step.requestId().equals(rootId))
					enabledScopes.add(StackRebaseScope.PARENTS);
				scopesByRequestId.put(step.requestId(), enabledScopes);
			}
			// A subtree can also have work when only a descendant is outdated.
			for (var node : pullRequestService.getStackGraph(project).getMergePathNodes(rootId, plan.outdatedRequestIds())) {
				if (childrenByTarget.containsKey(node.source()))
					scopesByRequestId.computeIfAbsent(node.id(), key -> EnumSet.noneOf(StackRebaseScope.class))
							.add(StackRebaseScope.SUBTREE);
			}
		}
		var tree = new Fragment("content", "treeFrag", this);
		var form = new Form<Void>("rebaseForm");
		tree.add(form);
		form.add(new BranchLink("trunk", new ProjectAndBranch(project, stack.trunk())));
		form.add(newRebaseButton("rebaseAll", request.getId(), StackRebaseScope.ENTIRE_STACK,
				_T("Rebase entire stack")).setVisible(!scopesByRequestId.isEmpty()));
		form.add(newBranchRows("rows", stack.trunk(), childrenByTarget, plan.outdatedRequestIds(), scopesByRequestId));
		return tree;
	}

	private Component newRebaseMenu(Long requestId, String requestLabel, Set<StackRebaseScope> enabledScopes) {
		var title = MessageFormat.format(_T("Rebase {0}"), requestLabel);
		var link = new DropdownLink("rebase", new AlignPlacement(100, 100, 100, 0, 4)) {
			@Override
			protected Component newContent(String id, FloatingPanel menu) {
				var content = new Fragment(id, "rebaseMenuFrag", PullRequestStackPanel.this);
				var form = new Form<Void>("options");
				content.add(form);
				form.add(newRebaseButton("single", requestId, StackRebaseScope.SINGLE,
						MessageFormat.format(_T("Rebase {0} only"), requestLabel))
						.setEnabled(enabledScopes.contains(StackRebaseScope.SINGLE)));
				form.add(newRebaseButton("parents", requestId, StackRebaseScope.PARENTS,
						MessageFormat.format(_T("Rebase {0} and its parents"), requestLabel))
						.setEnabled(enabledScopes.contains(StackRebaseScope.PARENTS)));
				form.add(newRebaseButton("subtree", requestId, StackRebaseScope.SUBTREE,
						MessageFormat.format(_T("Rebase {0} and its descendants"), requestLabel))
						.setEnabled(enabledScopes.contains(StackRebaseScope.SUBTREE)));
				return content;
			}
		};
		link.add(AttributeAppender.replace("aria-label", title));
		return link.setVisible(!enabledScopes.isEmpty());
	}

	private static class StackRebaseFailure extends TaskResult {
		private final Long selectedRequestId;

		private final StackRebaseScope scope;

		private final List<BranchFailure> branches;

		StackRebaseFailure(Long selectedRequestId, StackRebaseScope scope, List<BranchFailure> branches) {
			super(false, _T("Some stack branches could not be rebased. Completed updates were kept."));
			this.selectedRequestId = selectedRequestId;
			this.scope = scope;
			this.branches = branches;
		}

		@Override
		protected Component renderDetail(String id) {
			if (branches.isEmpty())
				return super.renderDetail(id);
			return new StackRebaseFailurePanel(id, branches, selectedRequestId, scope);
		}
	}

	private TaskButton newRebaseButton(String id, Long requestId, StackRebaseScope scope, String title) {
		var button = new TaskButton(id) {

			private StackRebasePlan plan;

			@Override
			protected boolean isCancellable() {
				return false;
			}

			@Override
			protected void onSubmit(AjaxRequestTarget target) {
				plan = pullRequestService.planStackRebase(pullRequestService.load(requestId), scope);
				var menu = findParent(FloatingPanel.class);
				if (menu != dropdown)
					menu.close();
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
						var rebaseSteps = plan.steps().stream()
								.map(step -> "<li>" + escapeHtml5(MessageFormat.format(_T("{0} onto {1}"),
										step.source(), step.target())) + "</li>")
								.collect(Collectors.joining());
						return escapeHtml5(title) + "<ol class='mt-3 mb-0'>" + rebaseSteps + "</ol>";
					}
				};
			}

			@Override
			protected String getTitle() {
				return title;
			}

			@Override
			protected TaskResult runTask(TaskLogger logger) {
				var outcomes = sessionService.call(() ->
						pullRequestService.rebaseStack(SecurityUtils.getUser(), plan, logger));
				var failures = outcomes.stream().filter(PullRequestService.StackRebaseOutcome::failed).toList();
				if (failures.isEmpty())
					return TaskResult.success(_T("Stack branches rebased"));

				var branches = new ArrayList<BranchFailure>();
				for (var failure : failures) {
					logger.warning(failure.describeFailure());
					var conflict = failure.conflict();
					if (conflict != null) {
						branches.add(new BranchFailure(failure.step(), conflict.fileCount(), conflict.paths(), true, null));
					} else if (failure.failureDetails() != null) {
						var unsupported = failure.failureDetails().unsupported();
						var cause = EnumUtils.getEnum(PullRequestMergeResult.Cause.class, unsupported.reason());
						var advice = cause != null ? PullRequestDetailPage.getResolutionAdvice(cause) : null;
						branches.add(new BranchFailure(failure.step(), unsupported.fileCount(), unsupported.paths(), false, advice));
					}
				}
				return new StackRebaseFailure(requestId, scope, branches);
			}
		};
		button.add(AttributeAppender.replace("aria-label", title));
		return button;
	}

	private Component newBranchRows(String id, String targetBranch, Map<String, List<Node>> childrenByTarget,
									Set<Long> outdatedRequestIds, Map<Long, Set<StackRebaseScope>> scopesByRequestId) {
		var fragment = new Fragment(id, "rowsFrag", this);
		var rows = childrenByTarget.getOrDefault(targetBranch, List.of());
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
				rowContent.add(new WebMarkupContainer("outdated").setVisible(outdatedRequestIds.contains(node.id())));
				var requestLabel = "#" + node.number();
				rowContent.add(newRebaseMenu(node.id(), requestLabel, scopesByRequestId.getOrDefault(node.id(), Set.of())));
				rowContent.add(new Label("title", node.title()));
				rowContent.add(new Label("number", requestLabel));
				var link = new ViewStateAwarePageLink<Void>("request", PullRequestActivitiesPage.class,
						PullRequestDetailPage.paramsOf(project, node.number()));
				link.add(AttributeAppender.replace("aria-label", node.title() + " " + requestLabel));
				if (current)
					link.add(AttributeAppender.replace("aria-current", "page"));
				rowContent.add(link);
				item.add(rowContent);
				item.add(newBranchRows("children", node.source(), childrenByTarget,
						outdatedRequestIds, scopesByRequestId));
			}
		});
		return fragment;
	}

}
