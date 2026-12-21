package io.onedev.server.event.project.issue;

import io.onedev.server.OneDev;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.IssueChangeService;
import io.onedev.server.service.UrlService;
import io.onedev.server.model.Group;
import io.onedev.server.model.IssueChange;
import io.onedev.server.model.User;
import io.onedev.server.model.support.issue.changedata.IssueStateChangeData;
import io.onedev.server.notification.ActivityDetail;
import io.onedev.server.util.ProjectScopedCommitAware;
import io.onedev.server.util.ProjectScopedCommit;
import io.onedev.server.util.commenttext.CommentText;
import io.onedev.server.util.commenttext.MarkdownText;

import org.jspecify.annotations.Nullable;
import java.io.Serial;
import java.util.Collection;
import java.util.Map;

public class IssueChanged extends IssueEvent implements ProjectScopedCommitAware {

	@Serial
	private static final long serialVersionUID = 1L;

	private final Long changeId;
	
	private final String comment;
	
	public IssueChanged(IssueChange change, @Nullable String comment) {
		this(change, comment, change.getUser().getType() != User.Type.SERVICE);
	}

	public IssueChanged(IssueChange change, @Nullable String comment, boolean sendNotifications) {
		super(change.getUser(), change.getDate(), change.getIssue(), sendNotifications);
		changeId = change.getId();
		this.comment = comment;
	}
	
	public IssueChange getChange() {
		return OneDev.getInstance(IssueChangeService.class).load(changeId);
	}

	@Override
	protected CommentText newCommentText() {
		return comment!=null? new MarkdownText(getProject(), comment): null;
	}

	@Nullable
	public String getComment() {
		return comment;
	}

	@Override
	public boolean affectsListing() {
		return getChange().affectsBoards();
	}

	@Override
	public Map<String, Collection<User>> getNewUsers() {
		return getChange().getData().getNewUsers();
	}

	@Override
	public Map<String, Group> getNewGroups() {
		return getChange().getData().getNewGroups();
	}

	@Override
	public String getActivityTitle() {
		return getChange().getData().getActivityTitle();
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return getChange().getData().getActivityDescription();
	}

	@Override
	public ActivityDescription getShortActivityDescription() {
		return getChange().getData().getShortActivityDescription();
	}

	@Override
	public ActivityDetail getActivityDetail() {
		return getChange().getData().getActivityDetail();
	}

	@Override
	public String getUrl() {
		return OneDev.getInstance(UrlService.class).urlFor(getChange(), true);
	}

	@Override
	public boolean isMinor() {
		return getChange().isMinor();
	}

	@Override
	public ProjectScopedCommit getProjectScopedCommit() {
		if (getChange().getData() instanceof IssueStateChangeData) {
			var project = getIssue().getProject();
			if (project.getDefaultBranch() != null)
				return new ProjectScopedCommit(project, project.getObjectId(project.getDefaultBranch(), true));
			else
				return null;
		} else {
			return null;
		}
	}

}
