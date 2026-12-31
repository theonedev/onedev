package io.onedev.server.web.page.project.pullrequests.detail;

import static io.onedev.server.web.translation.Translation._T;

import java.text.MessageFormat;
import java.util.List;

import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.list.ListItem;
import org.apache.wicket.markup.html.list.ListView;
import org.apache.wicket.markup.html.panel.GenericPanel;
import org.apache.wicket.model.IModel;

import io.onedev.server.git.pullrequest.PullRequestMergeResult;

class AffectedFilesPanel extends GenericPanel<Integer> {

	AffectedFilesPanel(String id, IModel<PullRequestMergeResult.Failure> failure) {
		this(id, failure.map(PullRequestMergeResult.Failure::fileCount), failure.map(PullRequestMergeResult.Failure::paths));
	}

	AffectedFilesPanel(String id, IModel<Integer> count, IModel<List<String>> paths) {
		super(id, count);
		add(new Label("count", count.map(value -> MessageFormat.format(_T("Affected files ({0})"), value))));
		add(new ListView<String>("paths", paths) {
			@Override
			protected void populateItem(ListItem<String> item) {
				item.add(new Label("path", item.getModel()));
			}
		});
	}

	@Override
	protected void onConfigure() {
		super.onConfigure();
		var count = getModelObject();
		setVisible(count != null && count != 0);
	}
}
