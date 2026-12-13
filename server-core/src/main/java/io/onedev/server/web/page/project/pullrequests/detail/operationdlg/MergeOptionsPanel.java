package io.onedev.server.web.page.project.pullrequests.detail.operationdlg;

import io.onedev.server.OneDev;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.pullrequest.PullRequestMergePlan;
import io.onedev.server.model.support.pullrequest.PullRequestStack;
import io.onedev.server.model.support.pullrequest.PullRequestStack.Node;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.web.component.modal.ModalPanel;
import io.onedev.server.web.editable.BeanContext;
import io.onedev.server.web.util.editbean.CommitMessageBean;
import jakarta.inject.Inject;
import org.apache.commons.lang3.StringUtils;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.jspecify.annotations.Nullable;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static io.onedev.server.model.support.pullrequest.MergeStrategy.REBASE_SOURCE_BRANCH_COMMITS;
import static io.onedev.server.web.translation.Translation._T;

public abstract class MergeOptionsPanel extends OperationPanel {

	@Inject
	protected PullRequestService pullRequestService;

	private final CommitMessageBean bean = new CommitMessageBean();

	private final @Nullable CommitMessageBean presetBean;

	private final Long requestId;

	private final @Nullable String stackSummary;
	
	public MergeOptionsPanel(String componentId, ModalPanel modal, PullRequest request, PullRequestStack stack) {
		this(componentId, modal, request, stack, false);
	}

	public MergeOptionsPanel(String componentId, ModalPanel modal, PullRequest request, PullRequestStack stack,
									   boolean offerOptionalCommitMessage) {
		super(componentId, modal);
		requestId = request.getId();
		presetBean = offerOptionalCommitMessage ? new CommitMessageBean() : null;
		if (stack.isStacked()) {
			var labels = stack.path().stream().map(node -> "#" + node.number()).toList();
			stackSummary = formatStackMerge(labels, stack.path().get(0).target(), stack);
		} else {
			stackSummary = null;
		}
	}
	
	@Override
	protected void onInitialize() {
		super.onInitialize();
		
		PullRequest request = getPullRequest();
		boolean showCommitMessage = presetBean != null || request.isMergeCommitMessageRequired();

		getForm().add(new Label("stackSummary", stackSummary).setVisible(!showCommitMessage && stackSummary != null));

		String description = null;
		if (presetBean != null) {
			presetBean.setCommitMessage(request.getAutoMerge().getCommitMessage());
			getForm().add(BeanContext.edit("commitMessage", presetBean));
		} else if (showCommitMessage) {
			var commitMessage = request.getAutoMerge().getCommitMessage();
			if (commitMessage == null)
				commitMessage = request.getDefaultMergeCommitMessage();
			bean.setCommitMessage(commitMessage);
			getForm().add(BeanContext.edit("commitMessage", bean));
		} else {
			getForm().add(new WebMarkupContainer("commitMessage").setVisible(false));
			if (stackSummary == null) {
				if (request.getMergeStrategy() == REBASE_SOURCE_BRANCH_COMMITS)
					description = _T("Source branch commits will be rebased onto target branch");
				else
					description = _T("Target branch will be fast-forwarded to source branch");
			}
		}
		getForm().add(new Label("description", description).setVisible(description != null));
	}

	public static @Nullable String describeStackMerge(PullRequestMergePlan plan, PullRequestStack stack) {
		if (plan.layers().size() == 1 && !stack.isStacked())
			return null;
		var numbers = stack.path().stream().collect(Collectors.toMap(Node::id, Node::number));
		var labels = new ArrayList<String>();
		for (var layer : plan.layers()) {
			var number = numbers.get(layer.requestId());
			if (number == null) {
				var request = OneDev.getInstance(PullRequestService.class).get(layer.requestId());
				if (request == null)
					return _T("A pull request in the saved merge plan was deleted.");
				number = request.getNumber();
			}
			labels.add("#" + number);
		}
		return formatStackMerge(labels, plan.targetBranch(), stack);
	}

	private static String formatStackMerge(List<String> labels, String targetBranch, PullRequestStack stack) {
		var format = stack.members().size() > stack.path().size()
				? _T("Merge {0} into {1} and rebase affected branches.") : _T("Merge {0} into {1}.");
		return MessageFormat.format(format, String.join(", ", labels), targetBranch);
	}

	protected final PullRequest getPullRequest() {
		return pullRequestService.load(requestId);
	}
	
	public @Nullable String getCommitMessage() {
		return presetBean != null ? StringUtils.defaultIfBlank(presetBean.getCommitMessage(), null) : bean.getCommitMessage();
	}

	@Override
	protected String getTitle() {
		var request = getPullRequest();
		if (request.isMergeCommitMessageRequired())
			return _T("Specify Commit Message");
		return _T(request.getMergeStrategy().toString());
	}

}
