package io.onedev.server.web.component.taskbutton;

import java.io.Serial;
import java.io.Serializable;

import org.apache.wicket.Component;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;

public class TaskResult implements Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

	private final boolean successful;

	private final Message message;

	public TaskResult(boolean successful, Message message) {
		this.successful = successful;
		this.message = message;
	}

	public TaskResult(boolean successful, String message) {
		this(successful, new PlainMessage(message));
	}

	public static TaskResult success(String message) {
		return new TaskResult(true, message);
	}

	public static TaskResult failure(String message) {
		return new TaskResult(false, message);
	}

	/** The caller must escape dynamic values embedded in the HTML. */
	public static TaskResult successHtml(String html) {
		return new TaskResult(true, new HtmlMessage(html));
	}

	public boolean isSuccessful() {
		return successful;
	}

	public Message getMessage() {
		return message;
	}

	/** Called on the Wicket request thread after the background task has finished. */
	public final Component render(String id) {
		return new TaskResultPanel(id, this);
	}

	protected Component renderDetail(String id) {
		return new WebMarkupContainer(id).setVisible(false);
	}

	public abstract static class Message implements Serializable {

		@Serial
		private static final long serialVersionUID = 1L;

		protected final String text;

		protected Message(String text) {
			this.text = text;
		}

		public abstract Component render(String id);
	}

	public static class PlainMessage extends Message {

		@Serial
		private static final long serialVersionUID = 1L;

		public PlainMessage(String text) {
			super(text);
		}

		@Override
		public Component render(String id) {
			return new Label(id, text);
		}
	}

	public static class HtmlMessage extends Message {

		@Serial
		private static final long serialVersionUID = 1L;

		public HtmlMessage(String html) {
			super(html);
		}

		@Override
		public Component render(String id) {
			return new Label(id, text).setEscapeModelStrings(false);
		}
	}

}
