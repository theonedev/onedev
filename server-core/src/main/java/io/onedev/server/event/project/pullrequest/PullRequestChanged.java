package io.onedev.server.event.project.pullrequest;

import io.onedev.server.OneDev;
import io.onedev.server.model.PullRequestChange;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestDiscardData;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestMergeData;
import io.onedev.server.notification.ActivityDetail;
import io.onedev.server.service.PullRequestChangeService;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.ContributingBranchesAware;
import io.onedev.server.util.ProjectScopedBranch;
import io.onedev.server.util.ProjectScopedCommit;
import io.onedev.server.util.commenttext.CommentText;
import io.onedev.server.util.commenttext.MarkdownText;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.util.Set;

public class PullRequestChanged extends PullRequestEvent implements ContributingBranchesAware {

	@Serial
	private static final long serialVersionUID = 1L;

	private final Long changeId;
	
	private final String note;

	private final ObjectId commitId;

	private final Set<ProjectScopedBranch> contributingBranches;
	
	public PullRequestChanged(PullRequestChange change, @Nullable String note) {
		super(change.getUser(), change.getDate(), change.getRequest());
		changeId = change.getId();
		this.note = note;
		var request = change.getRequest();
		if (change.getData() instanceof PullRequestMergeData && request.getMergePreview() != null) {
			var preview = request.getMergePreview();
			commitId = preview.getMergeCommitId();
			contributingBranches = preview.getContributingBranches();
		} else if (change.getData() instanceof PullRequestDiscardData) {
			commitId = request.getTargetProject().getObjectId(request.getTargetRef(), false);
			contributingBranches = Set.of(new ProjectScopedBranch(request.getTargetProject(), request.getTargetBranch()));
		} else {
			commitId = null;
			contributingBranches = null;
		}
	}

	@Override
	public PullRequestChange getChange() {
		return OneDev.getInstance(PullRequestChangeService.class).load(changeId);
	}

	@Override
	protected CommentText newCommentText() {
		return note!=null? new MarkdownText(getProject(), note): null;
	}
	
	@Nullable
	public String getComment() {
		return note;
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
	public @Nullable ActivityDetail getActivityDetail() {
		return getChange().getData().getActivityDetail();
	}

	@Override
	public ProjectScopedCommit getProjectScopedCommit() {
		return new ProjectScopedCommit(getProject(), commitId != null ? commitId : ObjectId.zeroId());
	}

	@Override
	public @Nullable Set<ProjectScopedBranch> getContributingBranches() {
		return contributingBranches;
	}

	@Override
	public String getUrl() {
		return OneDev.getInstance(UrlService.class).urlFor(getChange(), true);
	}

	@Override
	public boolean isMinor() {
		return getChange().isMinor();
	}
	
}
