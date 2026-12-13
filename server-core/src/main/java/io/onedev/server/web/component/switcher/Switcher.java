package io.onedev.server.web.component.switcher;

import java.io.Serial;
import java.util.ArrayList;
import java.util.List;

import org.apache.wicket.AttributeModifier;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.markup.ComponentTag;
import org.apache.wicket.markup.head.CssHeaderItem;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.list.ListItem;
import org.apache.wicket.markup.html.list.ListView;
import org.apache.wicket.markup.html.panel.GenericPanel;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.LoadableDetachableModel;
import org.apache.wicket.model.Model;

import io.onedev.server.web.component.svg.SpriteImage;

public class Switcher extends GenericPanel<List<SwitchItem>> {

	@Serial
	private static final long serialVersionUID = 1L;

	public Switcher(String id, IModel<List<SwitchItem>> itemsModel) {
		super(id, itemsModel);
	}

	public Switcher(String id, List<SwitchItem> items) {
		this(id, Model.ofList(new ArrayList<>(items)));
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		setOutputMarkupId(true);

		add(new ListView<SwitchItem>("items", getModel()) {

			@Override
			protected void populateItem(ListItem<SwitchItem> item) {
				var switchItem = item.getModelObject();
				var control = switchItem.newControl("control");
				if (switchItem.isActive())
					control.add(AttributeAppender.append("class", "active"));
				var tooltip = switchItem.getTooltip();
				if (tooltip != null) {
					control.add(AttributeModifier.replace("data-tippy-content", tooltip));
					if (switchItem.getLabel() == null)
						control.add(AttributeModifier.replace("aria-label", tooltip));
				}
				var iconHref = switchItem.getIconHref();
				if (iconHref != null)
					control.add(new SpriteImage("icon", iconHref));
				else
					control.add(new WebMarkupContainer("icon").setVisible(false));
				var label = switchItem.getLabel();
				if (label != null)
					control.add(new Label("label", label));
				else
					control.add(new WebMarkupContainer("label").setVisible(false));
				item.add(control);
			}

		});
	}

	@Override
	protected void onComponentTag(ComponentTag tag) {
		super.onComponentTag(tag);
		tag.append("class", "switcher", " ");
		boolean tabList = getModelObject().stream().anyMatch(SwitchItem::isTab);
		if (tabList) {
			tag.append("class", "nav", " ");
			if (tag.getAttribute("role") == null)
				tag.put("role", "tablist");
		} else if (tag.getAttribute("role") == null) {
			tag.put("role", "group");
		}
	}

	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(CssHeaderItem.forReference(new SwitcherCssResourceReference()));
	}

	@Override
	protected void onDetach() {
		var model = getModel();
		if (!(model instanceof LoadableDetachableModel<?> ldm) || ldm.isAttached()) {
			var items = model.getObject();
			if (items != null)
				items.forEach(SwitchItem::detach);
		}
		super.onDetach();
	}

}
