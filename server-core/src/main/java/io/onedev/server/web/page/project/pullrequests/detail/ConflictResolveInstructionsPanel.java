package io.onedev.server.web.page.project.pullrequests.detail;

import static io.onedev.server.model.support.pullrequest.MergeStrategy.CREATE_MERGE_COMMIT;
import static io.onedev.server.model.support.pullrequest.MergeStrategy.REBASE_SOURCE_BRANCH_COMMITS;
import static io.onedev.server.web.translation.Translation._T;

import java.util.List;

import org.apache.wicket.AttributeModifier;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.head.JavaScriptHeaderItem;
import org.apache.wicket.markup.head.OnDomReadyHeaderItem;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.panel.Fragment;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.IModel;
import org.eclipse.jgit.util.QuotedString;
import org.unbescape.javascript.JavaScriptEscape;

import io.onedev.server.model.PullRequest;
import io.onedev.server.web.component.codesnippet.CodeSnippetPanel;
import io.onedev.server.web.component.icontitle.IconTitle;
import io.onedev.server.web.component.link.copytoclipboard.CopyToClipboardResourceReference;
import io.onedev.server.web.component.project.gitprotocol.GitProtocolPanel;
import io.onedev.server.web.component.steplist.StepItem;
import io.onedev.server.web.component.steplist.StepListPanel;

abstract class ConflictResolveInstructionsPanel extends Panel {

	public ConflictResolveInstructionsPanel(String id) {
		super(id);
	}

	protected abstract PullRequest getPullRequest();

	@Override
	protected void onInitialize() {
		super.onInitialize();
		setOutputMarkupId(true);

		var request = getPullRequest();
		var strategy = request.getMergeStrategy();
		boolean rebase = strategy == REBASE_SOURCE_BRANCH_COMMITS;
		boolean sameRepo = request.getTargetProject().equals(request.getSourceProject());
		var srcRepoName = request.getSourceProject().getPath();
		var sourceBranch = QuotedString.BOURNE.quote(request.getSourceBranch());
		var targetBranch = QuotedString.BOURNE.quote(request.getTargetBranch());
		boolean noFastForward = strategy == CREATE_MERGE_COMMIT;

		var header = new WebMarkupContainer("header");
		header.add(new IconTitle("title", "terminal2", rebase
				? _T("Resolve Conflicts via Rebase")
				: _T("Resolve Conflicts via Merge")));
		if (!sameRepo)
			header.add(AttributeModifier.replace("class", "mb-4"));
		add(header);

		IModel<List<String>> step1CommandsModel = () -> {
			var targetRemote = sameRepo ? "origin"
					: QuotedString.BOURNE.quote(findParent(GitProtocolPanel.class).getProtocolUrl());
			String applyCommand;
			if (rebase)
				applyCommand = "git rebase FETCH_HEAD";
			else if (noFastForward)
				applyCommand = "git merge --no-ff FETCH_HEAD";
			else
				applyCommand = "git merge FETCH_HEAD";
			return List.of(
					"git checkout " + sourceBranch,
					"git fetch " + targetRemote + " " + targetBranch,
					applyCommand);
		};

		var step2Command = rebase
				? "git push --force-with-lease origin " + sourceBranch
				: "git push origin " + sourceBranch;

		add(new StepListPanel("body", List.of(
				StepItem.of(id -> {
					var fragment = new Fragment(id, rebase ? "rebaseStep1Frag" : "mergeStep1Frag", this);
					fragment.add(new Label("srcRepoName", srcRepoName));
					fragment.add(CodeSnippetPanel.ofCommands("commands", step1CommandsModel));
					return fragment;
				}),
				StepItem.of(id -> {
					var fragment = new Fragment(id, rebase ? "rebaseStep2Frag" : "mergeStep2Frag", this);
					fragment.add(CodeSnippetPanel.ofCommands("commands", step2Command));
					return fragment;
				}))));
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
