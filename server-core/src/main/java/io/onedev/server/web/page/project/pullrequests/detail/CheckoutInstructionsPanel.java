package io.onedev.server.web.page.project.pullrequests.detail;

import static io.onedev.server.web.translation.Translation._T;

import java.util.List;

import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.panel.Panel;
import org.jspecify.annotations.Nullable;

import io.onedev.server.web.component.codesnippet.CodeSnippetPanel;
import io.onedev.server.web.component.icontitle.IconTitle;
import io.onedev.server.web.component.switcher.SwitchItem;
import io.onedev.server.web.component.switcher.Switcher;

class CheckoutInstructionsPanel extends Panel {

	private final String headRef;

	private final @Nullable String mergeRef;

	CheckoutInstructionsPanel(String id, String headRef, @Nullable String mergeRef) {
		super(id);
		this.headRef = headRef;
		this.mergeRef = mergeRef;
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();

		boolean hasMergePreview = mergeRef != null;
		add(new IconTitle("title", "terminal2", hasMergePreview
				? _T("Check out to Local Directory")
				: _T("Checkout Pull Request Head")));

		var headPane = new WebMarkupContainer("headPane");
		headPane.add(CodeSnippetPanel.ofCommands("commands",
				"git fetch origin " + headRef,
				"git checkout FETCH_HEAD"));
		add(headPane);

		var mergePane = new WebMarkupContainer("mergePane");
		mergePane.setVisible(hasMergePreview);
		if (hasMergePreview) {
			mergePane.add(CodeSnippetPanel.ofCommands("commands",
					"git fetch origin " + mergeRef,
					"git checkout FETCH_HEAD"));
		}
		add(mergePane);

		add(new Switcher("switcher", List.of(
				SwitchItem.ofPane(_T("Head"), headPane, true),
				SwitchItem.ofPane(_T("Merge Preview"), mergePane, false)))
				.setVisible(hasMergePreview));
	}

}
