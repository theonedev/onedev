package io.onedev.server.notification;

/** HTML and plain-text versions of the same content, before or after applying an email template. */
public record NotificationBody(String html, String text) {}
