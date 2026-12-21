package io.onedev.server.web.component.codecomment;

import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.attributes.AjaxRequestAttributes;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.ajax.markup.html.form.AjaxButton;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.feedback.FencedFeedbackPanel;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.validation.validator.StringValidator;
import org.jspecify.annotations.Nullable;

import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.PullRequest;
import io.onedev.server.web.ajaxlistener.ConfirmLeaveListener;
import io.onedev.server.web.component.comment.CommentInput;

public abstract class NewCodeCommentForm extends Form<Void> {

	private final FencedFeedbackPanel feedback = new FencedFeedbackPanel("feedback", this);

	public NewCodeCommentForm(String id, CommentInput input, @Nullable PullRequest request) {
		this(id, request != null, false);
		add(input.add(StringValidator.maximumLength(CodeComment.MAX_CONTENT_LEN)));
	}

	public NewCodeCommentForm(String id, CommentInput input, CodeComment comment) {
		this(id, comment.getCompareContext().getPullRequest() != null, comment.isDraft());
		add(input.add(StringValidator.maximumLength(CodeCommentReply.MAX_CONTENT_LEN)));
	}

	private NewCodeCommentForm(String id, boolean inPullRequest, boolean draftOnly) {
		super(id);

		add(feedback.setOutputMarkupPlaceholderTag(true));
		add(new SaveButton("save", false).setVisible(!draftOnly));
		var saveDraft = new SaveButton("saveDraft", true);
		saveDraft.add(AttributeAppender.append("class", "btn-light-primary"));
		if (draftOnly)
			saveDraft.add(AttributeAppender.append("class", "default-submit"));
		add(saveDraft.setVisible(inPullRequest || draftOnly));

		add(new AjaxLink<Void>("cancel") {

			@Override
			protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
				super.updateAjaxAttributes(attributes);
				attributes.getAjaxCallListeners().add(new ConfirmLeaveListener(NewCodeCommentForm.this));
			}

			@Override
			public void onClick(AjaxRequestTarget target) {
				onCancel(target);
			}

		});
	}

	protected abstract void onSave(AjaxRequestTarget target, boolean draft);

	protected abstract void onCancel(AjaxRequestTarget target);

	private class SaveButton extends AjaxButton {

		private final boolean draft;

		SaveButton(String id, boolean draft) {
			super(id);
			this.draft = draft;
			add(AttributeAppender.append("class", "dirty-aware"));
		}

		@Override
		protected void onError(AjaxRequestTarget target) {
			target.add(feedback);
		}

		@Override
		protected void onSubmit(AjaxRequestTarget target) {
			onSave(target, draft);
			if (draft)
				CodeCommentDraftsChanged.send(target);
		}
	}

}
