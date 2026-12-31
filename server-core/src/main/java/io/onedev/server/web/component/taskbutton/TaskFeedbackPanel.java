package io.onedev.server.web.component.taskbutton;

import static io.onedev.server.web.translation.Translation._T;

import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.head.JavaScriptHeaderItem;
import org.apache.wicket.markup.head.OnDomReadyHeaderItem;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.IModel;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.server.OneDev;
import io.onedev.server.logging.LogEntry;
import io.onedev.server.web.behavior.AbstractPostAjaxBehavior;

abstract class TaskFeedbackPanel extends Panel {

	private final String title;

	private final boolean cancellable;

	private final WebMarkupContainer resultContainer = new WebMarkupContainer("result");

	public TaskFeedbackPanel(String id, String title, boolean cancellable) {
		super(id);
		this.title = title;
		this.cancellable = cancellable;
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		if (!cancellable)
			add(AttributeAppender.append("class", "modal-no-dismiss"));

		add(new Label("title", title));
		add(newCloseLink("closeIcon"));

		add(resultContainer.setOutputMarkupPlaceholderTag(true));
		showResult(getResult());

		var closeButton = newCloseLink("closeButton");
		closeButton.setBody(() -> resultContainer.isVisible() ? _T("OK") : _T("Cancel"));
		closeButton.add(AttributeAppender.append("class",
				(IModel<String>) () -> resultContainer.isVisible() ? "btn-primary" : "btn-secondary"));
		add(closeButton);

		add(new AbstractPostAjaxBehavior() {

			@Override
			protected void respond(AjaxRequestTarget target) {
				showResult(getResult());
				if (resultContainer.isVisible())
					target.add(closeButton, resultContainer);
				target.appendJavaScript(getUpdateScript());
			}

			private String getUpdateScript() {
				var data = Map.of("logEntries", getLogEntries(), "finished", resultContainer.isVisible());
				try {
					var json = OneDev.getInstance(ObjectMapper.class).writeValueAsString(data);
					return String.format("onedev.server.taskFeedback.processData('%s', %s, %s);",
							getMarkupId(), getCallbackFunction(), json);
				} catch (JsonProcessingException e) {
					throw new RuntimeException(e);
				}
			}

			@Override
			public void renderHead(Component component, IHeaderResponse response) {
				super.renderHead(component, response);

				response.render(OnDomReadyHeaderItem.forScript(getUpdateScript()));
			}
		});
	}

	private AjaxLink<Void> newCloseLink(String id) {
		return new AjaxLink<>(id) {
			@Override
			public void onClick(AjaxRequestTarget target) {
				onClose(target);
			}
		};
	}

	private void showResult(@Nullable TaskResult result) {
		resultContainer.setVisible(result != null);
		if (result != null)
			resultContainer.addOrReplace(result.render("content"));
	}

	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(JavaScriptHeaderItem.forReference(new TaskFeedbackResourceReference()));
	}

	protected abstract void onClose(AjaxRequestTarget target);

	protected abstract List<LogEntry> getLogEntries();

	@Nullable
	protected abstract TaskResult getResult();

}
