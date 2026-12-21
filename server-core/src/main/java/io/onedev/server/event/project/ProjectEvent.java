package io.onedev.server.event.project;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonProperty;

import io.onedev.server.OneDev;
import io.onedev.server.event.Event;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.notification.ActivityDetail;
import io.onedev.server.notification.HtmlTextRenderer;
import io.onedev.server.notification.NotificationBody;
import io.onedev.server.notification.NotificationRenderer;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.UrlService;
import io.onedev.server.service.UserService;
import io.onedev.server.util.commenttext.CommentText;

public abstract class ProjectEvent extends Event implements Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

	private static final ThreadLocal<List<Long>> participatingUserIdsHolder = new ThreadLocal<>();
	
	private final Long projectId;
	
	private final Long userId;
	
	private final Date date;

	private final List<Long> participatingUserIds;
	
	private transient Optional<CommentText> commentText;
	
	public ProjectEvent(@Nullable User user, Date date, Project project) {
		userId = User.idOf(user);
		this.date = date;
		projectId = project.getId();
		var inheritedParticipatingUserIds = participatingUserIdsHolder.get();
		if (inheritedParticipatingUserIds != null)
			participatingUserIds = new ArrayList<>(inheritedParticipatingUserIds);
		else
			participatingUserIds = new ArrayList<>();
		if (userId != null)
			participatingUserIds.add(userId);
	}

	public static void setContextualParticipatingUserIds(List<Long> participatingUserIds) {
		participatingUserIdsHolder.set(participatingUserIds);
	}

	public static void clearContextualParticipatingUserIds() {
		participatingUserIdsHolder.remove();
	}
	
	public Project getProject() {
		return OneDev.getInstance(ProjectService.class).load(projectId);
	}

	public Long getProjectId() {
		return projectId;
	}
	
	@Nullable
	public User getUser() {
		return userId != null? OneDev.getInstance(UserService.class).load(userId): null;
	}

	public Date getDate() {
		return date;
	}

	public List<Long> getParticipatingUserIds() {
		return participatingUserIds;
	}
	
	@Nullable
	public final CommentText getCommentText() {
		if (commentText == null)
			commentText = Optional.ofNullable(newCommentText());
		return commentText.orElse(null);
	}
	
	@Nullable
	protected CommentText newCommentText() {
		return null;
	}
	
	/** The activity detail excludes the event comment and source snippets. */
	@Nullable
	public ActivityDetail getActivityDetail() {
		return null;
	}
	
	/**
	 * Renders the body for both email and channels. Only request snippets for
	 * a destination allowed to receive source code.
	 */
	public final void renderBody(NotificationRenderer renderer, boolean includeCode) {
		if (includeCode && this instanceof CodeSnippetSupport.SingleComment single) {
			var snippet = single.getComment().getSnippet();
			if (snippet != null)
				renderer.snippet(snippet);
		}
		var comment = getCommentText();
		if (comment != null)
			renderer.comment(comment);
		renderDetail(renderer, includeCode);
	}

	protected void renderDetail(NotificationRenderer renderer, boolean includeCode) {
		var detail = getActivityDetail();
		if (detail != null)
			renderer.detail(detail);
	}

	/** Returns the body without source snippets, or {@code null} for a summary-only event. */
	public @Nullable NotificationBody getBody() {
		var renderer = new HtmlTextRenderer();
		renderBody(renderer, false);
		return renderer.getBody();
	}

	public String getUrl() {
		return OneDev.getInstance(UrlService.class).urlFor(getProject(), true);
	}
	
	@Nullable
	public String getLockName() {
		return null;
	}
	
	public boolean isMinor() {
		return false;
	}
	
	@JsonProperty("type")
	public String getType() {
		return getClass().getSimpleName();
	}

}
