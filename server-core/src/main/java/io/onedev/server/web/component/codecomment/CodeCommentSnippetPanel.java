package io.onedev.server.web.component.codecomment;

import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.apache.wicket.AttributeModifier;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.head.JavaScriptHeaderItem;
import org.apache.wicket.markup.head.OnDomReadyHeaderItem;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.panel.Panel;

import io.onedev.server.model.CodeComment;

public class CodeCommentSnippetPanel extends Panel {

	public CodeCommentSnippetPanel(String id, CodeComment comment) {
		super(id);
		var snippet = comment.getSnippet();
		if (snippet == null) {
			setVisible(false);
		} else {
			setOutputMarkupId(true);
			add(AttributeModifier.replace("data-file", comment.getMark().getBlobIdent().getName()));
			var numbers = IntStream.range(snippet.firstLine(), snippet.firstLine() + snippet.lines().size())
					.mapToObj(Integer::toString).collect(Collectors.joining("\n"));
			add(new Label("numbers", numbers));
			add(new Label("source", String.join("\n", snippet.lines())));
			add(new Label("ellipsis", "…").setVisible(snippet.truncated()));
		}
	}

	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(JavaScriptHeaderItem.forReference(new CodeCommentResourceReference()));
		response.render(OnDomReadyHeaderItem.forScript(
				"onedev.server.codeComment.highlightSnippet('" + getMarkupId() + "');"));
	}

}
