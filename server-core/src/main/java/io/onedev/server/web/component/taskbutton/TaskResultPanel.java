package io.onedev.server.web.component.taskbutton;

import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.markup.html.panel.Panel;

class TaskResultPanel extends Panel {

	TaskResultPanel(String id, TaskResult result) {
		super(id);
		var message = result.getMessage().render("message");
		message.add(AttributeAppender.append("class", result.isSuccessful() ? "alert-light-success" : "alert-light-danger"));
		add(message);
		add(result.renderDetail("detail"));
	}

}
