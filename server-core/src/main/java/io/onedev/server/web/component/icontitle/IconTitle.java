package io.onedev.server.web.component.icontitle;

import java.io.Serial;
import java.util.Locale;

import org.apache.wicket.markup.ComponentTag;
import org.apache.wicket.markup.head.CssHeaderItem;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.Model;

import io.onedev.server.web.component.svg.SpriteImage;

public class IconTitle extends Panel {

	@Serial
	private static final long serialVersionUID = 1L;

	public enum Style {
		INFO, WARNING, ERROR
	}

	private final IModel<String> iconHrefModel;

	private final IModel<String> titleModel;

	private final IModel<Style> styleModel;

	public IconTitle(String id, String iconHref, String title) {
		this(id, iconHref, title, Style.INFO);
	}

	public IconTitle(String id, String iconHref, String title, Style style) {
		this(id, Model.of(iconHref), Model.of(title), Model.of(style));
	}

	public IconTitle(String id, IModel<String> iconHrefModel, IModel<String> titleModel) {
		this(id, iconHrefModel, titleModel, Model.of(Style.INFO));
	}

	public IconTitle(String id, IModel<String> iconHrefModel, IModel<String> titleModel, IModel<Style> styleModel) {
		super(id);
		this.iconHrefModel = iconHrefModel;
		this.titleModel = titleModel;
		this.styleModel = styleModel;
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		var iconBadge = new WebMarkupContainer("iconBadge") {

			@Override
			protected void onComponentTag(ComponentTag tag) {
				super.onComponentTag(tag);
				tag.append("class", "icon-title-" + styleModel.getObject().name().toLowerCase(Locale.ROOT), " ");
			}

		};
		iconBadge.add(new SpriteImage("icon", iconHrefModel));
		add(iconBadge);
		add(new Label("title", titleModel));
	}

	@Override
	protected void onComponentTag(ComponentTag tag) {
		super.onComponentTag(tag);
		tag.append("class", "icon-title d-inline-flex align-items-center", " ");
	}

	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(CssHeaderItem.forReference(new IconTitleCssResourceReference()));
	}

	@Override
	protected void onDetach() {
		iconHrefModel.detach();
		titleModel.detach();
		styleModel.detach();
		super.onDetach();
	}

}
