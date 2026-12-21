package io.onedev.server.plugin.notification.discord;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.onedev.server.util.CollectionUtils;
import io.onedev.server.notification.ChannelNotificationManager;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.StringEntity;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;

@Singleton
public class DiscordNotificationManager extends ChannelNotificationManager<DiscordNotificationSetting> {

	@Inject
	private ObjectMapper objectMapper;

	@Override
	protected void post(HttpPost post, Message message) {
		var title = message.title();
		if (message.summary() != null)
			title = "**" + title.replace("\\", "\\\\").replace("*", "\\*") + "**";
		var footer = "[Click for more details](" + message.event().getUrl() + ")";
		var description = renderBody(message, sections -> renderMarkdown(sections, footer),
				text -> text.length() <= 4096);
		var embeds = List.of(CollectionUtils.newHashMap("description", description));

		try {
			var json = objectMapper.writeValueAsString(CollectionUtils.newHashMap(
					"content", title,
					"embeds", embeds));
			post.setEntity(new StringEntity(json, ContentType.APPLICATION_JSON));
		} catch (JsonProcessingException e) {
			throw new RuntimeException(e);
		}
	}
}
