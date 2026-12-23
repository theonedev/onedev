package io.onedev.server.notification;

import com.nimbusds.jose.util.IOUtils;
import com.vladsch.flexmark.ast.Image;
import com.vladsch.flexmark.ast.Link;
import com.vladsch.flexmark.formatter.NodeFormattingHandler;
import io.onedev.server.event.Listen;
import io.onedev.server.event.project.CodeSnippetSupport;
import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.event.project.RefUpdated;
import io.onedev.server.event.project.build.BuildEvent;
import io.onedev.server.event.project.codecomment.CodeCommentEdited;
import io.onedev.server.event.project.codecomment.CodeCommentEvent;
import io.onedev.server.event.project.issue.IssueEvent;
import io.onedev.server.event.project.pack.PackEvent;
import io.onedev.server.event.project.pullrequest.PullRequestCodeCommentDraftsPublished;
import io.onedev.server.event.project.pullrequest.PullRequestEvent;
import io.onedev.server.markdown.ExternalLinkFormatter;
import io.onedev.server.markdown.MarkdownFormatter;
import io.onedev.server.model.Build;
import io.onedev.server.model.Pack;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.model.support.channelnotification.ChannelNotification;
import io.onedev.server.model.support.channelnotification.ChannelNotificationSetting;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.util.ReflectionUtils;
import org.apache.http.HttpEntity;
import org.apache.http.HttpStatus;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClientBuilder;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.revwalk.RevCommit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import static io.onedev.server.notification.NotificationUtils.formatActivity;
import static io.onedev.server.notification.NotificationUtils.formatBuildSummary;
import static io.onedev.server.notification.NotificationUtils.formatBuildTitle;
import static io.onedev.server.notification.NotificationUtils.formatCommitSummary;
import static io.onedev.server.notification.NotificationUtils.formatCommitTitle;
import static io.onedev.server.notification.NotificationUtils.formatPackagePublication;
import static io.onedev.server.notification.NotificationUtils.formatPackageTitle;
import static io.onedev.server.notification.NotificationUtils.getSubject;
import static java.lang.String.format;

public abstract class ChannelNotificationManager<T extends ChannelNotificationSetting> {

	private static final Logger logger = LoggerFactory.getLogger(ChannelNotificationManager.class);

	private final Class<T> settingClass;

	@SuppressWarnings("unchecked")
	public ChannelNotificationManager() {
		List<Class<?>> typeArguments = ReflectionUtils.getTypeArguments(ChannelNotificationManager.class, getClass());
		if (typeArguments.size() == 1 && ChannelNotificationSetting.class.isAssignableFrom(typeArguments.get(0))) {
			settingClass = (Class<T>) typeArguments.get(0);
		} else {
			throw new RuntimeException("Super class of channel notification manager implementation must " + "be ChannelNotificationManager and must realize the type argument <T>");
		}
	}

	@Sessional
	@Listen
	public void on(IssueEvent event) {
		if (!event.isMinor() && event.isSendNotifications()) {
			var title = getSubject(event.getIssue(), event.getActivityTitle(), false);
			postIfApplicable(new Message(title, formatActivity(event), event));
		}
	}

	@Sessional
	@Listen
	public void on(PullRequestEvent event) {
		if (!event.isMinor() && (event.getUser() == null || event.getUser().getType() != User.Type.SERVICE)) {
			var title = getSubject(event.getRequest(), event.getActivityTitle(), false);
			postIfApplicable(new Message(title, formatActivity(event), event));
		}
	}

	@Sessional
	@Listen
	public void on(BuildEvent event) {
		if (!event.isMinor() && (event.getUser() == null || event.getUser().getType() != User.Type.SERVICE)) {
			Build build = event.getBuild();
			postIfApplicable(new Message(formatBuildTitle(build), formatBuildSummary(build), event));
		}
	}

	@Sessional
	@Listen
	public void on(PackEvent event) {
		if (event.getUser().getType() != User.Type.SERVICE) {
			Pack pack = event.getPack();
			postIfApplicable(new Message(formatPackageTitle(pack), formatPackagePublication(pack), event));
		}
	}
	
	@Sessional
	@Listen
	public void on(RefUpdated event) {
		if (!event.getNewCommitId().equals(ObjectId.zeroId())) {
			Project project = event.getProject();
			RevCommit commit = project.getRevCommit(event.getNewCommitId(), false);
			if (commit != null)
				postIfApplicable(new Message(formatCommitTitle(event, commit), formatCommitSummary(event, commit), event));
		}
	}

	@Sessional
	@Listen
	public void on(CodeCommentEvent event) {
		if (!(event instanceof CodeCommentEdited) && event.getUser().getType() != User.Type.SERVICE) {
			var title = getSubject(event.getComment(), event.getActivityTitle(), false);
			postIfApplicable(new Message(title, formatActivity(event), event));
		}
	}

	private Collection<ChannelNotification> getNotifications(Project project) {
		Map<String, ChannelNotification> notifications = new HashMap<>();
		do {
			T setting = project.getContributedSetting(settingClass);
			for (var notification : setting.getNotifications())
				notifications.putIfAbsent(notification.getWebhookUrl(), notification);
			project = project.getParent();
		} while (project != null);

		return notifications.values();
	}

	protected record Message(String title, String summary, ProjectEvent event) {
		public String fallbackText() {
			return title + "\n" + summary;
		}
	}

	private void postIfApplicable(Message message) {
		var event = message.event();
		for (ChannelNotification notification : getNotifications(event.getProject())) {
			if (notification.matches(event)) {
				try (CloseableHttpClient client = HttpClientBuilder.create().useSystemProperties().build()) {
					HttpPost post = new HttpPost(notification.getWebhookUrl());
					post(post, message);
					try (CloseableHttpResponse response = client.execute(post)) {
						if (response.getStatusLine().getStatusCode() != HttpStatus.SC_OK && response.getStatusLine().getStatusCode() != HttpStatus.SC_NO_CONTENT) {
							HttpEntity responseEntity = response.getEntity();
							String errorMessage;
							if (responseEntity != null) {
								String content = IOUtils.readInputStreamToString(responseEntity.getContent());
								errorMessage = format("Error sending channel notification (status code: %d, response: %s)", response.getStatusLine().getStatusCode(), content);
							} else {
								errorMessage = format("Error sending channel notification (status code: %d)", response.getStatusLine().getStatusCode());
							}
							logger.error(errorMessage);
						}
					}
				} catch (Exception e) {
					logger.error("Error sending channel notification", e);
				}
			}
		}
	}
	
	protected enum SectionType { TEXT, MARKDOWN, CODE }

	protected record Section(SectionType type, String text) {
		public Section withText(String text) {
			return new Section(type, text);
		}
	}

	/**
	 * A matching webhook receives snippets for its whole audience. Keep source
	 * separate from Markdown so each integration can display it literally.
	 */
	protected <R> R renderBody(Message message, Function<List<Section>, R> render, Predicate<R> fits) {
		var renderer = new ChannelRenderer(message.summary());
		var event = message.event();
		event.renderBody(renderer);
		var body = render.apply(renderer.getSections());
		if (!(event instanceof CodeSnippetSupport) || fits.test(body))
			return body;

		// Omit the entire code discussion, keeping a separate review note if it fits.
		if (event instanceof PullRequestCodeCommentDraftsPublished && event.getCommentText() != null) {
			var withNote = new ChannelRenderer(message.summary());
			withNote.comment(event.getCommentText());
			body = render.apply(withNote.getSections());
			if (fits.test(body))
				return body;
		}
		return render.apply(List.of(new Section(SectionType.TEXT, message.summary())));
	}

	protected String renderMarkdown(List<Section> body, String eventUrl) {
		var sections = new ArrayList<String>();
		for (var section : body) {
			sections.add(switch (section.type()) {
				case TEXT -> section.text();
				case MARKDOWN -> MarkdownFormatter.format(section.text(), Set.of(
						new NodeFormattingHandler<>(Link.class, new ExternalLinkFormatter<>()),
						new NodeFormattingHandler<>(Image.class, new ExternalLinkFormatter<>())));
				case CODE -> fencedCode(section.text());
			});
		}
		sections.add("[View details](" + eventUrl + ")");
		return String.join("\n\n", sections);
	}

	protected static String fencedCode(String code) {
		// Break up backtick runs in the source so they cannot close the code block.
		return "```\n" + code.replace("``", "`\u200B`") + "```";
	}

	protected abstract void post(HttpPost post, Message message);

}
