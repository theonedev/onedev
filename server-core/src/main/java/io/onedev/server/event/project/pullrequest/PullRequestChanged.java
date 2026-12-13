package io.onedev.server.event.project.pullrequest;

import java.io.Serial;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import org.eclipse.jgit.lib.ObjectId;

import io.onedev.server.OneDev;
import io.onedev.server.service.PullRequestChangeService;
import io.onedev.server.service.UrlService;
import io.onedev.server.model.PullRequestChange;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestDiscardData;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestMergeData;
import io.onedev.server.util.ContributingBranchesAware;
import io.onedev.server.util.ProjectScopedBranch;
import io.onedev.server.util.ProjectScopedCommit;
import io.onedev.server.util.commenttext.CommentText;
import io.onedev.server.util.commenttext.MarkdownText;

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
	public String getActivity() {
		return getChange().getData().getActivity();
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
