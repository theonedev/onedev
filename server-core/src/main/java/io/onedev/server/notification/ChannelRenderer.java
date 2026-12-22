package io.onedev.server.notification;

import java.util.ArrayList;
import java.util.List;

import io.onedev.server.notification.ChannelNotificationManager.Section;
import io.onedev.server.notification.ChannelNotificationManager.SectionType;
import io.onedev.server.util.CodeCommentSnippet;
import io.onedev.server.util.commenttext.CommentText;
import io.onedev.server.util.commenttext.MarkdownText;

/** Renders the summary and ordered event content as sections for channel integrations. */
final class ChannelRenderer implements NotificationRenderer {

	private final List<Section> sections = new ArrayList<>();

	ChannelRenderer(String summary) {
		sections.add(new Section(SectionType.TEXT, summary));
	}

	List<Section> getSections() {
		return sections;
	}

	@Override
	public void comment(CommentText comment) {
		var type = comment instanceof MarkdownText ? SectionType.MARKDOWN : SectionType.TEXT;
		sections.add(new Section(type, comment.getPlainContent()));
	}

	@Override
	public void detail(ActivityDetail detail) {
		sections.add(new Section(SectionType.TEXT, detail.getTextVersion()));
	}

	@Override
	public void file(String label, String url) {
		sections.add(new Section(SectionType.TEXT, label + " (" + url + ")"));
	}

	@Override
	public void snippet(CodeCommentSnippet snippet) {
		sections.add(new Section(SectionType.CODE, snippet.format()));
	}

}
