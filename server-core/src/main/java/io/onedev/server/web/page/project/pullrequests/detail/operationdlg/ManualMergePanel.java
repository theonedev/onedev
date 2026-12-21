package io.onedev.server.web.page.project.pullrequests.detail.operationdlg;

import io.onedev.commons.utils.TaskLogger;
import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.pullrequest.PullRequestMergePlan;
import io.onedev.server.model.support.pullrequest.PullRequestStack;
import io.onedev.server.persistence.SessionService;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.web.component.modal.ModalPanel;
import io.onedev.server.web.component.taskbutton.TaskButton;
import io.onedev.server.web.component.taskbutton.TaskResult;
import io.onedev.server.web.component.taskbutton.TaskResult.PlainMessage;
import jakarta.inject.Inject;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.markup.html.form.AjaxButton;
import org.jspecify.annotations.Nullable;

import static io.onedev.server.web.translation.Translation._T;

public abstract class ManualMergePanel extends MergeOptionsPanel {

	@Inject
	private SessionService sessionService;

	private final PullRequestMergePlan plan;

	private final boolean stacked;

	public ManualMergePanel(String id, ModalPanel modal, PullRequest request, PullRequestStack stack) {
		super(id, modal, request, stack);
		plan = pullRequestService.planMerge(request, stack);
		stacked = stack.isStacked();
	}

	@Override
	protected @Nullable String operate(AjaxRequestTarget target) {
		try {
			pullRequestService.merge(SecurityUtils.getSubject(), getPullRequest(), getCommitMessage(), plan, null)
					.forEach(getSession()::warn);
		} catch (UnauthorizedException e) {
			return _T("Cannot perform this operation now");
		}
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
					var warnings = sessionService.call(() -> pullRequestService.merge(SecurityUtils.getSubject(),
							getPullRequest(), commitMessage, plan, logger));
					warnings.forEach(logger::warning);
					var message = warnings.isEmpty() ? _T("Pull request merged") : _T("Pull request merged with rebase warnings");
					return new TaskResult(true, new PlainMessage(message));
				} catch (NotAcceptableException e) {
					return new TaskResult(false, new PlainMessage(e.getMessage()));
				} catch (UnauthorizedException e) {
					return new TaskResult(false, new PlainMessage(_T("Cannot perform this operation now")));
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
