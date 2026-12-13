package io.onedev.server.web.component.switcher;

import java.io.Serial;

import org.apache.wicket.AttributeModifier;
import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.markup.ComponentTag;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.model.IDetachable;
import org.apache.wicket.model.IModel;
import org.danekja.java.util.function.serializable.SerializableConsumer;
import org.jspecify.annotations.Nullable;

public abstract class SwitchItem implements IDetachable {

	@Serial
	private static final long serialVersionUID = 1L;

	@Nullable
	public String getLabel() {
		return null;
	}

	@Nullable
	public String getIconHref() {
		return null;
	}

	@Nullable
	public String getTooltip() {
		return null;
	}

	public abstract boolean isActive();

	public boolean isTab() {
		return false;
	}

	public abstract WebMarkupContainer newControl(String id);

	@Override
	public void detach() {
	}

	public static SwitchItem ofPane(String label, Component pane, boolean active) {
		pane.setOutputMarkupId(true);
		return new SwitchItem() {

			@Serial
			private static final long serialVersionUID = 1L;

			@Override
			public String getLabel() {
				return label;
			}

			@Override
			public boolean isActive() {
				return active;
			}

			@Override
			public boolean isTab() {
				return true;
			}

			@Override
			public WebMarkupContainer newControl(String id) {
				var control = new WebMarkupContainer(id) {

					@Override
					protected void onComponentTag(ComponentTag tag) {
						super.onComponentTag(tag);
						tag.put("data-toggle", "pill");
						tag.put("role", "tab");
						tag.put("aria-selected", String.valueOf(isActive()));
					}

				};
				control.add(AttributeModifier.replace("data-target", (IModel<String>) () -> "#" + pane.getMarkupId()));
				control.add(AttributeModifier.replace("aria-controls", (IModel<String>) pane::getMarkupId));
				return control;
			}

		};
	}

	public static SwitchItem ofAjax(String label, IModel<Boolean> activeModel,
			SerializableConsumer<AjaxRequestTarget> onSelect) {
		return new SwitchItem() {

			@Serial
			private static final long serialVersionUID = 1L;

			@Override
			public String getLabel() {
				return label;
			}

			@Override
			public boolean isActive() {
				return Boolean.TRUE.equals(activeModel.getObject());
			}

			@Override
			public WebMarkupContainer newControl(String id) {
				return new AjaxLink<Void>(id) {

					@Override
					protected void onComponentTag(ComponentTag tag) {
						super.onComponentTag(tag);
						tag.put("aria-pressed", String.valueOf(isActive()));
					}

					@Override
					public void onClick(AjaxRequestTarget target) {
						if (!isActive()) {
							onSelect.accept(target);
							target.add(findParent(Switcher.class));
						}
					}

				};
			}

			@Override
			public void detach() {
				activeModel.detach();
			}

		};
	}

}
