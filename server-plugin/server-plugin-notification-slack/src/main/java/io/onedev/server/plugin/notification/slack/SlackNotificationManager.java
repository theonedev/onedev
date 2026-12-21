package io.onedev.server.plugin.notification.slack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.StringEntity;
import org.jetbrains.annotations.NotNull;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vladsch.flexmark.ast.Emphasis;
import com.vladsch.flexmark.ast.Image;
import com.vladsch.flexmark.ast.InlineLinkNode;
import com.vladsch.flexmark.ast.Link;
import com.vladsch.flexmark.ast.StrongEmphasis;
import com.vladsch.flexmark.formatter.MarkdownWriter;
import com.vladsch.flexmark.formatter.NodeFormatterContext;
import com.vladsch.flexmark.formatter.NodeFormattingHandler;
import com.vladsch.flexmark.formatter.NodeFormattingHandler.CustomNodeFormatter;

import io.onedev.server.markdown.MarkdownFormatter;
import io.onedev.server.notification.ChannelNotificationManager;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.CollectionUtils;

@Singleton
public class SlackNotificationManager extends ChannelNotificationManager<SlackNotificationSetting> {

	@Inject
	private ObjectMapper objectMapper;

	@Inject
	private UrlService urlService;

	private void renderInlineLink(@NotNull InlineLinkNode node, @NotNull NodeFormatterContext context,
			@NotNull MarkdownWriter markdown) {
		markdown.append("<");
		markdown.append(urlService.toExternalUrl(node.getUrl().toString()));
		markdown.append("|");
		context.renderChildren(node);
		markdown.append(">");
	}

	private String formatMarkdown(String markdown) {
		Set<NodeFormattingHandler<?>> handlers = new HashSet<>();
		handlers.add(new NodeFormattingHandler<>(Emphasis.class, new CustomNodeFormatter<Emphasis>() {

			@Override
			public void render(@NotNull Emphasis node, @NotNull NodeFormatterContext context,
							   @NotNull MarkdownWriter markdown) {
				markdown.append("_");
				context.renderChildren(node);
				markdown.append("_");
			}

		}));
		handlers.add(new NodeFormattingHandler<>(StrongEmphasis.class, new CustomNodeFormatter<StrongEmphasis>() {

			@Override
			public void render(@NotNull StrongEmphasis node, @NotNull NodeFormatterContext context,
							   @NotNull MarkdownWriter markdown) {
				markdown.append("*");
				context.renderChildren(node);
				markdown.append("*");
			}

		}));
		handlers.add(new NodeFormattingHandler<>(Link.class, new CustomNodeFormatter<Link>() {

			@Override
			public void render(@NotNull Link node, @NotNull NodeFormatterContext context,
							   @NotNull MarkdownWriter markdown) {
				renderInlineLink(node, context, markdown);
			}

		}));
		handlers.add(new NodeFormattingHandler<>(Image.class, new CustomNodeFormatter<Image>() {

			@Override
			public void render(@NotNull Image node, @NotNull NodeFormatterContext context,
							   @NotNull MarkdownWriter markdown) {
				renderInlineLink(node, context, markdown);
			}

		}));

		return MarkdownFormatter.format(markdown, handlers);
	}

	private List<Section> renderSections(List<Section> sections) {
		var formatted = new ArrayList<Section>();
		for (var section : sections) {
			var text = switch (section.type()) {
				case TEXT -> section.text();
				case MARKDOWN -> formatMarkdown(section.text());
				case CODE -> fencedCode(section.text().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"));
			};
			formatted.add(section.withText(text));
		}
		return formatted;
	}

	@Override
	protected void post(HttpPost post, Message message) {
		List<Object> blocks = new ArrayList<>();

		// Slack limits header blocks to 150 characters. Keep longer titles intact.
		var useHeader = message.summary() != null && message.title().length() <= 150;
		blocks.add(CollectionUtils.newHashMap(
				"type", useHeader ? "header" : "section",
				"text", CollectionUtils.newHashMap(
						"type", "plain_text",
						"text", message.title())));

		// Reserve a block each for the title and the link.
		var body = renderBody(message, this::renderSections, sections ->
				sections.size() <= 48 && sections.stream().allMatch(it -> it.text().length() <= 3000));
		for (var section : body) {
			blocks.add(CollectionUtils.newHashMap(
					"type", "section",
					"text", CollectionUtils.newHashMap(
							"type", section.type() == SectionType.TEXT ? "plain_text" : "mrkdwn",
							"text", section.text())));
		}

		blocks.add(CollectionUtils.newHashMap(
				"type", "section",
				"text", CollectionUtils.newHashMap(
						"type", "mrkdwn",
						"text", "<" + message.event().getUrl() + "|Click here for details>")));

		try {
			var json = objectMapper.writeValueAsString(CollectionUtils.newHashMap(
					"text", message.fallbackText(),
					"blocks", blocks));
			post.setEntity(new StringEntity(json, ContentType.APPLICATION_JSON));
		} catch (JsonProcessingException e) {
			throw new RuntimeException(e);
		}
	}
}
