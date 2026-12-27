package io.onedev.server.web.page.admin.buildsetting.agent;

import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.IModel;

import io.onedev.server.web.component.link.copytoclipboard.CopyToClipboardLink;

class AgentTokenPanel extends Panel {

	private transient String value;

	AgentTokenPanel(String id) {
		super(id);
		setOutputMarkupPlaceholderTag(true);
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();

		IModel<String> model = () -> value;
		add(new Label("value", model));
		add(new CopyToClipboardLink("copy", model));
	}

	void reveal(String value) {
		this.value = value;
	}

	@Override
	protected void onConfigure() {
		super.onConfigure();
		setVisible(value != null);
	}

	@Override
	protected void onDetach() {
		value = null;
		super.onDetach();
	}

}
