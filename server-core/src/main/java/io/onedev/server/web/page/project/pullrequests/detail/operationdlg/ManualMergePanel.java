package io.onedev.server.web.page.project.pullrequests.detail.operationdlg;

import io.onedev.commons.utils.TaskLogger;
import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.pullrequest.PullRequestStack;
import io.onedev.server.persistence.SessionService;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.web.component.modal.ModalPanel;
import io.onedev.server.web.component.taskbutton.TaskButton;
import io.onedev.server.web.component.taskbutton.TaskResult;
import jakarta.inject.Inject;
import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.markup.html.form.AjaxButton;
import org.jspecify.annotations.Nullable;

import static io.onedev.server.web.translation.Translation._T;

public abstract class ManualMergePanel extends MergeOptionsPanel {

	@Inject
	private SessionService sessionService;

	private final String planToken;

	private final boolean stacked;

	public ManualMergePanel(String id, ModalPanel modal, PullRequest request, PullRequestStack stack) {
		super(id, modal, request, stack);
		planToken = pullRequestService.planMerge(request, stack).token();
		stacked = stack.isStacked();
	}

	@Override
	protected @Nullable String operate(AjaxRequestTarget target) {
		pullRequestService.merge(SecurityUtils.getUser(), getPullRequest(), getCommitMessage(), planToken, null)
				.forEach(error -> getSession().warn(error.describeFailure()));
		onCompleted(target);
		return null;
	}

	@Override
	protected Component newFooter(String id) {
		if (stacked)
			return newDefaultFooter(id, this::newMergeButton);
		return super.newFooter(id);
	}

	private AjaxButton newMergeButton(String id) {
		return new TaskButton(id) {

			private @Nullable String commitMessage;

			@Override
			protected String getTitle() {
				return _T("Merge pull request");
			}

			@Override
			protected void onSubmit(AjaxRequestTarget target) {
				commitMessage = getCommitMessage();
				submitTask(target);
				closeModal();
			}

			@Override
			protected boolean isCancellable() {
				// Git refs may already have been published while the transaction is still finishing.
				return false;
			}

			@Override
			protected TaskResult runTask(TaskLogger logger) {
				try {
					var warnings = sessionService.call(() -> pullRequestService.merge(SecurityUtils.getUser(),
							getPullRequest(), commitMessage, planToken, logger));
					warnings.forEach(error -> logger.warning(error.describeFailure()));
					var message = warnings.isEmpty() ? _T("Pull request merged") : _T("Pull request merged with rebase warnings");
					return TaskResult.success(message);
				} catch (NotAcceptableException e) {
					return TaskResult.failure(e.getMessage());
				}
			}

			@Override
			protected void onCompleted(AjaxRequestTarget target, boolean successful) {
				ManualMergePanel.this.onCompleted(target);
			}
		};
	}

	protected abstract void onCompleted(AjaxRequestTarget target);

}
