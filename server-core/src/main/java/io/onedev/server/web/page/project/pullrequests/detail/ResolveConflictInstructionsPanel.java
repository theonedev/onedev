package io.onedev.server.web.page.project.pullrequests.detail;

import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.service.PullRequestService.StackRebaseScope;
import io.onedev.server.web.component.codesnippet.CodeSnippetPanel;
import io.onedev.server.web.component.icontitle.IconTitle;
import io.onedev.server.web.component.link.copytoclipboard.CopyToClipboardResourceReference;
import io.onedev.server.web.component.project.gitprotocol.GitProtocolPanel;
import io.onedev.server.web.component.steplist.StepItem;
import io.onedev.server.web.component.steplist.StepListPanel;
import io.onedev.server.web.component.switcher.SwitchItem;
import io.onedev.server.web.component.switcher.Switcher;
import org.apache.wicket.AttributeModifier;
import org.apache.wicket.Component;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.head.JavaScriptHeaderItem;
import org.apache.wicket.markup.head.OnDomReadyHeaderItem;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.panel.Fragment;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.IModel;
import org.eclipse.jgit.util.QuotedString;
import org.jspecify.annotations.Nullable;
import org.unbescape.javascript.JavaScriptEscape;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

import static io.onedev.server.web.translation.Translation._T;
import static java.util.Objects.requireNonNull;

class ResolveConflictInstructionsPanel extends Panel {

	record Branch(String source, String target) implements Serializable {}

	private final String projectPath;

	private final List<Branch> branches;

	private final boolean fork;

	private final boolean stack;

	private final @Nullable String todCommand;

	static Component forRequest(String id, IModel<PullRequest> requestModel) {
		var request = requestModel.getObject();
		if (request.getSourceProject() == null)
			return new WebMarkupContainer(id).setVisible(false);
		if (request.getTargetProject().equals(request.getSourceProject()))
			return new ResolveConflictInstructionsPanel(id, request);
		return new GitProtocolPanel(id) {
			@Override
			protected Component newContent(String componentId) {
				return new ResolveConflictInstructionsPanel(componentId, requestModel.getObject());
			}

			@Override
			protected Project getProject() {
				return requestModel.getObject().getTargetProject();
			}
		};
	}

	private ResolveConflictInstructionsPanel(String id, PullRequest request) {
		this(id, request, StackRebaseScope.SINGLE,
				List.of(new Branch(request.getSourceBranch(), request.getTargetBranch())), true);
	}

	ResolveConflictInstructionsPanel(String id, PullRequest selected, StackRebaseScope scope,
									 List<Branch> branches, boolean allowTod) {
		super(id);
		projectPath = selected.getSourceProject().getPath();
		this.branches = branches;
		fork = !selected.getTargetProject().equals(selected.getSourceProject());
		stack = scope != StackRebaseScope.SINGLE;
		if (allowTod && !fork) {
			var flag = switch (scope) {
				case SINGLE -> "";
				case PARENTS -> " --parents";
				case SUBTREE -> " --subtree";
				case ENTIRE_STACK -> " --all";
			};
			todCommand = "tod pr rebase " + QuotedString.BOURNE.quote(selected.getReference().toString()) + flag;
		} else {
			todCommand = null;
		}
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		setOutputMarkupId(true);

		var header = new WebMarkupContainer("header");
		header.add(new IconTitle("title", "terminal2", _T("Resolve Conflicts")));
		if (fork)
			header.add(AttributeModifier.replace("class", "mb-4"));
		add(header);

		var todPane = new StepListPanel("todPane", List.of(
				startStep(stack ? "todStackStep1Frag" : "todStep1Frag", () -> List.of(todCommand)),
				finishStep("todStep2Frag", "tod pr rebase --continue")));
		add(todPane.setVisible(todCommand != null));

		var steps = new ArrayList<StepItem>();
		for (var branch : branches) {
			var source = QuotedString.BOURNE.quote(branch.source());
			var target = QuotedString.BOURNE.quote(branch.target());
			steps.add(startStep("rebaseStep1Frag", () -> {
				var remote = fork
						? QuotedString.BOURNE.quote(requireNonNull(findParent(GitProtocolPanel.class)).getProtocolUrl())
						: "origin";
				return List.of("git checkout " + source, "git fetch " + remote + " " + target, "git rebase FETCH_HEAD");
			}));
			steps.add(finishStep("rebaseStep2Frag", "git push --force-with-lease origin " + source));
		}
		if (stack)
			steps.add(StepItem.of(_T("After pushing the resolved branches, retry the same stack rebase to update any skipped branches.")));
		var gitPane = new StepListPanel("gitPane", steps);
		if (todCommand == null)
			gitPane.add(AttributeAppender.append("class", "active"));
		add(gitPane);

		header.add(new Switcher("switcher", List.of(
				SwitchItem.ofPane("tod", todPane, true),
				SwitchItem.ofPane("Git", gitPane, false)))
				.setVisible(todCommand != null));
	}

	private StepItem startStep(String fragmentId, IModel<List<String>> commands) {
		return StepItem.of(id -> {
			var fragment = new Fragment(id, fragmentId, this);
			fragment.add(new Label("srcRepoName", projectPath));
			fragment.add(CodeSnippetPanel.ofCommands("commands", commands));
			return fragment;
		});
	}

	private StepItem finishStep(String fragmentId, String command) {
		return StepItem.of(id -> {
			var fragment = new Fragment(id, fragmentId, this);
			fragment.add(CodeSnippetPanel.ofCommands("commands", command));
			return fragment;
		});
	}

	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(JavaScriptHeaderItem.forReference(new CopyToClipboardResourceReference()));
		String script = String.format("onedev.server.copyToClipboard.initCodeSpans($('#%s'), '%s', '%s');",
				getMarkupId(),
				JavaScriptEscape.escapeJavaScript(_T("Click to copy")),
				JavaScriptEscape.escapeJavaScript(_T("Copied")));
		response.render(OnDomReadyHeaderItem.forScript(script));
	}

}
