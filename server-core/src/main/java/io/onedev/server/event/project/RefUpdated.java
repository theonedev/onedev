package io.onedev.server.event.project;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;
import java.util.Date;

import org.jspecify.annotations.Nullable;

import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.revwalk.RevCommit;

import io.onedev.server.OneDev;
import io.onedev.server.git.GitUtils;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.model.support.Activity;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.ProjectScopedCommitAware;
import io.onedev.server.util.ProjectScopedCommit;
import io.onedev.server.util.commenttext.CommentText;
import io.onedev.server.util.commenttext.PlainText;

public class RefUpdated extends ProjectEvent implements Activity, ProjectScopedCommitAware {
	
	@Serial
	private static final long serialVersionUID = 1L;

	private final String refName;
	
	private final ObjectId oldCommitId;
	
	private final ObjectId newCommitId;
	
	private transient ProjectScopedCommit commit;
	
	public RefUpdated(@Nullable User user, Project project, String refName, 
			ObjectId oldCommitId, ObjectId newCommitId) {
		super(user, new Date(), project);
		this.refName = refName;
		this.oldCommitId = oldCommitId;
		this.newCommitId = newCommitId;
	}

	public RefUpdated(Project project, String refName, ObjectId oldCommitId, ObjectId newCommitId) {
		this(null, project, refName, oldCommitId, newCommitId);
	}
	
	public static boolean isValidRef(String refName) {
		return refName.startsWith(Constants.R_HEADS) || refName.startsWith(Constants.R_TAGS);
	}

	public String getRefName() {
		return refName;
	}

	public ObjectId getOldCommitId() {
		return oldCommitId;
	}

	public ObjectId getNewCommitId() {
		return newCommitId;
	}

	@Override
	public Project getProject() {
		Project project = super.getProject();
		if (!newCommitId.equals(ObjectId.zeroId())) 
			project.cacheObjectId(refName, newCommitId);
		else
			project.cacheObjectId(refName, null);
		return project;
	}

	@Override
	public ProjectScopedCommit getProjectScopedCommit() {
		if (commit == null)
			commit = new ProjectScopedCommit(getProject(), newCommitId);
		return commit;
	}

	@Override
	public String getActivityTitle() {
		if (GitUtils.ref2branch(refName) != null)
			return "Branch updated";
		else if (GitUtils.ref2tag(refName) != null)
			return "Tag created";
		else
			return "Ref updated";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		var branch = GitUtils.ref2branch(refName);
		if (branch != null)
			return action("updated branch '" + branch + "'", "Branch '" + branch + "' was updated");
		var tag = GitUtils.ref2tag(refName);
		if (tag != null)
			return action("created tag '" + tag + "'", "Tag '" + tag + "' was created");
		return action("updated ref '" + refName + "'", "Ref '" + refName + "' was updated");
	}
	
	@Override
	protected CommentText newCommentText() {
		if (!newCommitId.equals(ObjectId.zeroId())) { 
			RevCommit commit = getProject().getRevCommit(newCommitId, false);
			if (commit != null) {
				String detailMessage = GitUtils.getDetailMessage(commit);
				if (detailMessage != null)
					return new PlainText(detailMessage);
			}
		}
		return null;
	}

	@Override
	public String getUrl() {
		if (newCommitId != null)
			return OneDev.getInstance(UrlService.class).urlFor(getProject(), newCommitId, true);
		else
			throw new UnsupportedOperationException();
	}
	
}
