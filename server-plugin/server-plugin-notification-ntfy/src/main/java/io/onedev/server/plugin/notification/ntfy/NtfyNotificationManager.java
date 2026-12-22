package io.onedev.server.plugin.notification.ntfy;

import io.onedev.server.notification.ChannelNotificationManager;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.StringEntity;

import jakarta.inject.Singleton;

import static java.nio.charset.StandardCharsets.*;
import static org.apache.http.entity.ContentType.create;

@Singleton
public class NtfyNotificationManager extends ChannelNotificationManager<NtfyNotificationSetting> {

	@Override
	protected void post(HttpPost post, Message message) {
		post.setHeader("Markdown", "yes");
		post.setHeader("Title", message.title());
		var url = message.event().getUrl();
		post.setHeader("Click", url);

		var body = renderBody(message, sections -> renderMarkdown(sections, url),
				text -> text.getBytes(UTF_8).length <= 4096);
		post.setEntity(new StringEntity(body, create("text/markdown", UTF_8)));
	}
}
