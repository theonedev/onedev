package io.onedev.server.web.component.steplist;

import java.io.Serial;
import java.util.ArrayList;
import java.util.List;

import org.apache.wicket.markup.head.CssHeaderItem;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.html.list.ListItem;
import org.apache.wicket.markup.html.list.ListView;
import org.apache.wicket.markup.html.panel.GenericPanel;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.LoadableDetachableModel;
import org.apache.wicket.model.Model;

public class StepListPanel extends GenericPanel<List<StepItem>> {

	@Serial
	private static final long serialVersionUID = 1L;

	public StepListPanel(String id, IModel<List<StepItem>> itemsModel) {
		super(id, itemsModel);
	}

	public StepListPanel(String id, List<StepItem> items) {
		this(id, Model.ofList(new ArrayList<>(items)));
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		setOutputMarkupId(true);

		add(new ListView<StepItem>("items", getModel()) {

			@Override
			protected ListItem<StepItem> newItem(int index, IModel<StepItem> itemModel) {
				return new ListItem<>(index, itemModel) {

					@Override
					protected void onConfigure() {
						super.onConfigure();
						boolean visible = getModelObject().isVisible();
						if (visible) {
							var content = get("content");
							content.configure();
							visible = content.determineVisibility();
						}
						setVisible(visible);
					}

				};
			}

			@Override
			protected void populateItem(ListItem<StepItem> item) {
				item.add(item.getModelObject().newContent("content"));
			}

		});
	}

	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(CssHeaderItem.forReference(new StepListCssResourceReference()));
	}

	@Override
	protected void onDetach() {
		var model = getModel();
		if (!(model instanceof LoadableDetachableModel<?> ldm) || ldm.isAttached()) {
			var items = model.getObject();
			if (items != null)
				items.forEach(StepItem::detach);
		}
		super.onDetach();
	}

}
