package io.onedev.server.notification;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Collection;
import java.util.List;

import org.apache.http.client.methods.HttpPost;
import org.junit.jupiter.api.Test;

import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.model.Project;
import io.onedev.server.model.support.channelnotification.ChannelNotification;
import io.onedev.server.model.support.channelnotification.ChannelNotificationSetting;

public class ChannelNotificationManagerTest {

	private static class NotificationManager extends ChannelNotificationManager<ChannelNotificationSetting> {
		@Override
		protected void post(HttpPost post, String title, ProjectEvent event) {
			fail("This test must not send notifications");
		}
	}

	@Test
	void integrationsInheritParentSettingsAndOverrideDuplicateWebhookUrls() throws Exception {
		var root = new Project();
		root.setId(1L);
		var child = new Project();
		child.setId(2L);
		child.setParent(root);
		var defaultNotification = new ChannelNotification();
		defaultNotification.setWebhookUrl("https://example.invalid/default");
		var overriddenNotification = new ChannelNotification();
		overriddenNotification.setWebhookUrl("https://example.invalid/override");
		var childNotification = new ChannelNotification();
		childNotification.setWebhookUrl(overriddenNotification.getWebhookUrl());
		var defaultSettings = new ChannelNotificationSetting();
		defaultSettings.setNotifications(List.of(defaultNotification, overriddenNotification));
		var childSettings = new ChannelNotificationSetting();
		childSettings.setNotifications(List.of(childNotification));
		child.setContributedSetting(ChannelNotificationSetting.class, childSettings);
		root.setContributedSetting(ChannelNotificationSetting.class, defaultSettings);
		var method = ChannelNotificationManager.class.getDeclaredMethod("getNotifications", Project.class);
		method.setAccessible(true);
		var notifications = (Collection<?>) method.invoke(new NotificationManager(), child);
		assertEquals(2, notifications.size());
		assertTrue(notifications.contains(defaultNotification));
		assertTrue(notifications.contains(childNotification));
		assertFalse(notifications.contains(overriddenNotification));
	}
}
