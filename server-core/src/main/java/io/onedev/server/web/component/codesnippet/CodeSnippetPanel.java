package io.onedev.server.web.component.codesnippet;

import java.io.Serial;
import java.util.Arrays;
import java.util.List;

import org.apache.wicket.markup.ComponentTag;
import org.apache.wicket.markup.head.CssHeaderItem;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.list.ListItem;
import org.apache.wicket.markup.html.list.ListView;
import org.apache.wicket.markup.html.panel.Fragment;
import org.apache.wicket.markup.html.panel.GenericPanel;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.Model;

import io.onedev.server.web.component.link.copytoclipboard.CopyToClipboardLink;

public class CodeSnippetPanel extends GenericPanel<String> {

	@Serial
	private static final long serialVersionUID = 1L;

	private final boolean shellPrompt;

	public CodeSnippetPanel(String id, IModel<String> model) {
		this(id, model, false);
	}

	public CodeSnippetPanel(String id, IModel<String> model, boolean shellPrompt) {
		super(id, model);
		this.shellPrompt = shellPrompt;
	}

	public static CodeSnippetPanel ofCommands(String id, String... commands) {
		return ofCommands(id, List.of(commands));
	}

	public static CodeSnippetPanel ofCommands(String id, List<String> commands) {
		return new CodeSnippetPanel(id, Model.of(String.join("\n", commands)), true);
	}

	public static CodeSnippetPanel ofCommands(String id, IModel<List<String>> commandsModel) {
		return new CodeSnippetPanel(id, new IModel<String>() {

			@Serial
			private static final long serialVersionUID = 1L;

			@Override
			public String getObject() {
				return String.join("\n", commandsModel.getObject());
			}

			@Override
			public void detach() {
				commandsModel.detach();
			}

		}, true);
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		if (shellPrompt) {
			var fragment = new Fragment("content", "commandsFrag", this);
			fragment.add(new ListView<String>("lines", () -> {
				var value = getModelObject();
				return value != null && !value.isEmpty() ? Arrays.asList(value.split("\r?\n")) : List.of();
			}) {

				@Override
				protected void populateItem(ListItem<String> item) {
					item.add(new Label("line", item.getModel()));
				}

			});
			add(fragment);
		} else {
			var fragment = new Fragment("content", "codeFrag", this);
			fragment.add(new Label("code", getModel()));
			add(fragment);
		}
		add(new CopyToClipboardLink("copy", getModel()));
	}

	@Override
	protected void onComponentTag(ComponentTag tag) {
		super.onComponentTag(tag);
		tag.append("class", "code code-snippet d-flex align-items-start", " ");
	}

	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(CssHeaderItem.forReference(new CodeSnippetCssResourceReference()));
	}

}
