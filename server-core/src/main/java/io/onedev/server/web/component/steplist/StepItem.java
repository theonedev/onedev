package io.onedev.server.web.component.steplist;

import java.io.Serial;

import org.apache.wicket.Component;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.model.IDetachable;
import org.apache.wicket.model.IModel;
import org.danekja.java.util.function.serializable.SerializableFunction;

public abstract class StepItem implements IDetachable {

	@Serial
	private static final long serialVersionUID = 1L;

	public abstract Component newContent(String id);

	public boolean isVisible() {
		return true;
	}

	@Override
	public void detach() {
	}

	public static StepItem of(SerializableFunction<String, Component> contentFactory) {
		return new StepItem() {

			@Serial
			private static final long serialVersionUID = 1L;

			@Override
			public Component newContent(String id) {
				return contentFactory.apply(id);
			}

		};
	}

	public static StepItem of(String text) {
		return new StepItem() {

			@Serial
			private static final long serialVersionUID = 1L;

			@Override
			public Component newContent(String id) {
				return new Label(id, text);
			}

		};
	}

	public static StepItem of(IModel<String> textModel) {
		return new StepItem() {

			@Serial
			private static final long serialVersionUID = 1L;

			@Override
			public Component newContent(String id) {
				return new Label(id, textModel);
			}

			@Override
			public void detach() {
				textModel.detach();
			}

		};
	}

}
