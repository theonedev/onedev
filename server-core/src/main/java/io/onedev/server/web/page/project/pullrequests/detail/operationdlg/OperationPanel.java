package io.onedev.server.web.page.project.pullrequests.detail.operationdlg;

import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.web.ajaxlistener.ConfirmLeaveListener;
import io.onedev.server.web.component.modal.ModalPanel;
import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.attributes.AjaxRequestAttributes;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.ajax.markup.html.form.AjaxButton;
import org.apache.wicket.feedback.FeedbackMessage;
import org.apache.wicket.feedback.FencedFeedbackPanel;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.html.panel.Panel;
import org.jspecify.annotations.Nullable;
import org.unbescape.html.HtmlEscape;

import java.util.function.Function;

public abstract class OperationPanel extends Panel {

	private final ModalPanel modal;

	private Form<?> form;

	protected OperationPanel(String componentId, ModalPanel modal) {
		super(componentId);
		this.modal = modal;
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();

		form = new Form<Void>("form");
		form.setOutputMarkupId(true);
		add(form);

		form.add(new Label("title", getTitle()));

		form.add(new FencedFeedbackPanel("feedback", form) {

			@Override
			protected Component newMessageDisplayComponent(String id, FeedbackMessage message) {
				return super.newMessageDisplayComponent(id, message).setEscapeModelStrings(false);
			}

		});

		form.add(newCloseLink("close"));
		form.add(newFooter("footer"));
		setOutputMarkupId(true);
	}

	protected Component newFooter(String id) {
		return newDefaultFooter(id, this::newSubmitButton);
	}

	protected final Component newDefaultFooter(String id, Function<String, AjaxButton> submitFactory) {
		var footer = new WebMarkupContainer(id);
		footer.add(submitFactory.apply("ok"));
		footer.add(newCloseLink("cancel"));
		return footer;
	}

	protected final AjaxLink<Void> newCloseLink(String id) {
		return new AjaxLink<>(id) {

			@Override
			protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
				super.updateAjaxAttributes(attributes);
				attributes.getAjaxCallListeners().add(new ConfirmLeaveListener());
			}

			@Override
			public void onClick(AjaxRequestTarget target) {
				closeModal();
			}

		};
	}

	protected final AjaxButton newSubmitButton(String id) {
		return new AjaxButton(id) {

			@Override
			public void onSubmit(AjaxRequestTarget target) {
				super.onSubmit(target);
				OperationPanel.this.onSubmit(target);

				target.prependJavaScript(String.format("$('#%s').data('dirty', $('#%s').hasClass('dirty'))",
						OperationPanel.this.getMarkupId(), form.getMarkupId()));
				target.appendJavaScript(String.format(""
						+ "if ($('#%s').data('dirty')) "
						+ "  onedev.server.form.markDirty($('#%s'))",
						OperationPanel.this.getMarkupId(), form.getMarkupId()));
			}

			@Override
			protected void onError(AjaxRequestTarget target) {
				super.onError(target);
				target.add(form);
			}

		};
	}

	protected void onSubmit(AjaxRequestTarget target) {
		String errorMessage;
		try {
			errorMessage = operate(target);
		} catch (NotAcceptableException e) {
			errorMessage = e.getMessage();
		}
		if (errorMessage == null) {
			closeModal();
		} else {
			form.error(HtmlEscape.escapeHtml5(errorMessage));
			target.add(form);
		}
	}

	protected final void closeModal() {
		modal.close();
	}

	@Nullable
	protected abstract String operate(AjaxRequestTarget target);

	protected final Form<?> getForm() {
		return form;
	}

	protected abstract String getTitle();

}
