package io.onedev.server.web.component.lastactivity;

import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.panel.Panel;

import io.onedev.server.model.support.LastActivity;
import io.onedev.server.util.DateUtils;
import io.onedev.server.web.component.user.ident.Mode;
import io.onedev.server.web.component.user.ident.UserIdentPanel;

public class LastActivityPanel extends Panel {

	public LastActivityPanel(String id, LastActivity activity) {
		super(id);

		add(new Label("description", activity.getDescription()));
		if (activity.getUser() != null)
			add(new UserIdentPanel("user", activity.getUser(), Mode.NAME));
		else
			add(new WebMarkupContainer("user").setVisible(false));
		add(new Label("date", DateUtils.formatAge(activity.getDate()))
				.add(new AttributeAppender("data-tippy-content", DateUtils.formatDateTime(activity.getDate()))));
	}

}
