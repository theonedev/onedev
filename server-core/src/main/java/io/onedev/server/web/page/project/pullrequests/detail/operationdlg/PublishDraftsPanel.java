package io.onedev.server.web.page.project.pullrequests.detail.operationdlg;

import static io.onedev.server.web.translation.Translation._T;

import java.text.MessageFormat;
import java.util.HashSet;
import java.util.List;

import org.apache.commons.lang3.StringUtils;
import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.attributes.AjaxRequestAttributes;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.Radio;
import org.apache.wicket.markup.html.form.RadioGroup;
import org.apache.wicket.markup.html.link.ExternalLink;
import org.apache.wicket.markup.repeater.RepeatingView;
import org.apache.wicket.model.Model;
import org.jspecify.annotations.Nullable;

import io.onedev.server.model.CodeComment;
import io.onedev.server.model.PullRequest;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.CodeCommentService.PublishAction;
import io.onedev.server.util.CodeCommentDraft;
import io.onedev.server.web.ajaxlistener.ConfirmClickListener;
import io.onedev.server.web.component.codecomment.CodeCommentDraftsChanged;
import io.onedev.server.web.component.codecomment.CodeCommentSnippetPanel;
import io.onedev.server.web.component.markdown.MarkdownViewer;
import io.onedev.server.web.component.modal.ModalPanel;
import io.onedev.server.web.page.base.BasePage;
import jakarta.inject.Inject;

public abstract class PublishDraftsPanel extends CommentableOperationPanel {

	@Inject
	private CodeCommentService codeCommentService;

	private List<CodeCommentDraft> drafts;

	private RadioGroup<PublishAction> action;

	public PublishDraftsPanel(String id, ModalPanel modal, Long latestUpdateId) {
		super(id, modal, latestUpdateId);
	}

	@Override
	protected Component newFooter(String id) {
		return new WebMarkupContainer(id).setVisible(false);
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();

		drafts = codeCommentService.queryDrafts(SecurityUtils.getAuthUser(), getLatestUpdate().getRequest());
		var form = getForm();
		action = new RadioGroup<>("action", Model.of(PublishAction.PUBLISH)) {
			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(canReview());
			}
		};
		action.setRenderBodyOnly(false);
		action.setRequired(true);
		action.add(new Radio<>("commentOnly", Model.of(PublishAction.PUBLISH)));
		action.add(new Radio<>("approve", Model.of(PublishAction.APPROVE)));
		action.add(new Radio<>("requestChanges", Model.of(PublishAction.REQUEST_CHANGES)));
		form.add(action);
		form.add(newSubmitButton("publish"));
		form.add(newCloseLink("cancel"));
		form.add(new Label("draftsHeading", MessageFormat.format(_T("Drafts ({0})"), drafts.size())));
		form.add(new AjaxLink<Void>("deleteAll") {
			@Override
			protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
				super.updateAjaxAttributes(attributes);
				attributes.getAjaxCallListeners().add(new ConfirmClickListener(
						_T("Delete the drafts shown here and discard the note? This cannot be undone.")));
			}

			@Override
			public void onClick(AjaxRequestTarget target) {
				codeCommentService.deleteDrafts(SecurityUtils.getSubject(), getLatestUpdate().getRequest().getProject(), drafts);
				closeModal();
				CodeCommentDraftsChanged.send(target, drafts);
			}
		}.setVisible(!drafts.isEmpty()));

		var rows = new RepeatingView("drafts");
		form.add(rows);
		for (var draft : drafts) {
			var row = new WebMarkupContainer(rows.newChildId());
			rows.add(row);
			var pattern = draft.replyId() == null ? _T("Comment on {0}") : _T("Reply on {0}");
			row.add(new ExternalLink("file", draft.url(false), MessageFormat.format(pattern, draft.fileLocation())));
			row.add(new CodeCommentSnippetPanel("snippet", draft.comment()));
			row.add(new MarkdownViewer("content", draft::content, null));
		}
	}

	private PublishAction getPublishAction() {
		return action.isVisible() ? action.getModelObject() : PublishAction.PUBLISH;
	}

	@Override
	protected boolean requiresLatestUpdate() {
		return getPublishAction() != PublishAction.PUBLISH;
	}

	@Override
	protected @Nullable String operate(AjaxRequestTarget target) {
		var update = getLatestUpdate();
		codeCommentService.publishDrafts(SecurityUtils.getSubject(), update, drafts, getPublishAction(),
				StringUtils.isBlank(getComment()) ? null : getComment());
		var observables = new HashSet<String>();
		observables.add(PullRequest.getChangeObservable(update.getRequest().getId()));
		for (var draft : drafts)
			observables.add(CodeComment.getChangeObservable(draft.commentId()));
		((BasePage) getPage()).notifyObservablesChange(target, observables);
		return null;
	}

	@Override
	protected String getTitle() {
		return _T("Publish Drafts");
	}

	protected abstract boolean canReview();
}
