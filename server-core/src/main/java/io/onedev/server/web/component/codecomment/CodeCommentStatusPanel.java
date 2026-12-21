package io.onedev.server.web.component.codecomment;

import static io.onedev.server.web.translation.Translation._T;

import java.text.MessageFormat;

import org.apache.wicket.Component;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.IModel;

import io.onedev.server.model.CodeComment;
import io.onedev.server.web.component.svg.SpriteImage;

public class CodeCommentStatusPanel extends Panel {

	public CodeCommentStatusPanel(String id, IModel<CodeComment> commentModel) {
		super(id, commentModel);
		setOutputMarkupPlaceholderTag(true);

		add(newStatusIcon("icon", commentModel));
		add(new Label("description", (IModel<String>) () -> {
			var comment = commentModel.getObject();
			var user = comment.getStatusChangedBy();
			if (user == null)
				return "";
			return MessageFormat.format(comment.isResolved() ? _T("Last resolved by {0}") : _T("Last unresolved by {0}"),
					user.getDisplayName());
		}));
	}

	static Component newStatusIcon(String id, IModel<CodeComment> commentModel) {
		return new SpriteImage(id, () -> commentModel.getObject().isResolved() ? "tick-circle-o" : "dot")
				.add(AttributeAppender.append("class", (IModel<String>) () ->
						commentModel.getObject().isResolved() ? "text-success" : "text-warning"))
				.add(AttributeAppender.replace("data-tippy-content", (IModel<String>) () ->
						commentModel.getObject().isResolved() ? _T("Resolved") : _T("Unresolved")));
	}

	@Override
	protected void onConfigure() {
		super.onConfigure();
		setVisible(getDefaultModelObject() instanceof CodeComment comment && !comment.isDraft());
	}

}
