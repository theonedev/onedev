package io.onedev.server.model.support.pullrequest;

import io.onedev.server.git.pullrequest.PullRequestMergeResult;
import io.onedev.server.git.pullrequest.PullRequestMergeResult.Failure;
import io.onedev.server.model.PullRequest;
import io.onedev.server.util.ProjectScopedBranch;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Lob;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import java.io.Serializable;
import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

@Embeddable
public class MergePreview implements Serializable {
	
	public static final String COLUMN_LANDING_COMMIT_HASH = "PREVIEW_LANDING_COMMIT";
	
	public static final String COLUMN_HEAD_COMMIT_HASH = "PREVIEW_HEAD";
	
	public static final String COLUMN_MERGE_STRATEGY = "PREVIEW_MERGE_STRATEGY";
	
	public static final String COLUMN_MERGE_COMMIT_HASH = "PREVIEW_MERGE_COMMIT";
	
	public static final String PROP_MERGED_COMMIT_HASH = "mergeCommitHash";
	
	public static final String PROP_HEAD_COMMIT_HASH = "headCommitHash";
	
	@Column(name="PREVIEW_TARGET_BRANCH")
	private String targetBranch;

	@Lob
	@Column(name="PREVIEW_CONTRIBUTING_BRANCHES")
	private HashSet<ProjectScopedBranch> contributingBranches;

	/** Commit the source is merged onto, which can be the parent PR's merge preview. */
	@Column(name=COLUMN_LANDING_COMMIT_HASH)
	private String landingCommitHash;
	
	@Column(name=COLUMN_HEAD_COMMIT_HASH)
	private String headCommitHash;
	
	@Column(name=COLUMN_MERGE_STRATEGY)
	private MergeStrategy mergeStrategy;
	
	@Column(name=COLUMN_MERGE_COMMIT_HASH)
	private String mergeCommitHash;
	
	@Column(name="PREVIEW_STACK_INPUTS")
	private String stackInputs;

	@Column(name="PREVIEW_UPDATE_ID")
	private Long updateId;

	@Lob
	@Column(name="PREVIEW_FAILURE")
	private Failure failure;

	public @Nullable Failure getFailure() {
		return failure;
	}

	public Long getUpdateId() {
		return updateId;
	}

	public void setUpdateId(Long updateId) {
		this.updateId = updateId;
	}

	public Set<ProjectScopedBranch> getContributingBranches() {
		return Collections.unmodifiableSet(contributingBranches);
	}

	public void setContributingBranches(Set<ProjectScopedBranch> contributingBranches) {
		this.contributingBranches = new HashSet<>(contributingBranches);
	}

	public String getTargetBranch() {
		return targetBranch;
	}

	public void setTargetBranch(String targetBranch) {
		this.targetBranch = targetBranch;
	}

	public @Nullable String getStackInputs() {
		return stackInputs;
	}

	public String getLandingCommitHash() {
		return landingCommitHash;
	}

	public String getHeadCommitHash() {
		return headCommitHash;
	}

	public MergeStrategy getMergeStrategy() {
		return mergeStrategy;
	}

	public void setLandingCommitHash(String landingCommitHash) {
		this.landingCommitHash = landingCommitHash;
	}

	public void setHeadCommitHash(String headCommitHash) {
		this.headCommitHash = headCommitHash;
	}

	public void setMergeStrategy(MergeStrategy mergeStrategy) {
		this.mergeStrategy = mergeStrategy;
	}

	/**
	 * Merge commit hash 
	 * 
	 * @return
	 * 			null if there are conflicts
	 */
	@Nullable
	public String getMergeCommitHash() {
		return mergeCommitHash;
	}

	public void setMergeCommitHash(@Nullable String mergeCommitHash) {
		this.mergeCommitHash = mergeCommitHash;
	}

	public ObjectId getLandingCommitId() {
		return ObjectId.fromString(landingCommitHash);
	}

	public ObjectId getHeadCommitId() {
		return ObjectId.fromString(headCommitHash);
	}

	@Nullable
	public ObjectId getMergeCommitId() {
		return mergeCommitHash != null? ObjectId.fromString(mergeCommitHash):  null;
	}

	public static MergePreview fromResult(PullRequest request, ObjectId landing,
			Set<ProjectScopedBranch> contributingBranches, @Nullable String stackInputs, PullRequestMergeResult result) {
		var preview = new MergePreview();
		preview.setContributingBranches(contributingBranches);
		preview.setTargetBranch(request.getTargetBranch());
		preview.setLandingCommitHash(landing.name());
		preview.updateId = request.getLatestUpdate().getId();
		preview.stackInputs = stackInputs;
		preview.setHeadCommitHash(request.getLatestUpdate().getHeadCommitHash());
		preview.setMergeStrategy(request.getMergeStrategy());
		if (result.commit() != null)
			preview.setMergeCommitHash(result.commit().name());
		preview.failure = result.failure();
		return preview;
	}

	public boolean canServeAsParent(PullRequest parent) {
		// The parent branch can advance before its push is recorded as a PR update.
		return mergeCommitHash != null && getHeadCommitId().equals(parent.getSourceHead());
	}

	public boolean isUpToDate(PullRequest request) {
		return isUpToDate(request, request.getTarget().getObjectId(false), null);
	}

	public boolean isUpToDate(PullRequest request, @Nullable ObjectId landing, @Nullable String inputs) {
		return request.getTargetBranch().equals(targetBranch)
				&& Objects.equals(updateId, request.getLatestUpdate().getId())
				&& getHeadCommitHash().equals(request.getLatestUpdate().getHeadCommitHash())
				&& landing != null && landing.name().equals(landingCommitHash)
				&& Objects.equals(inputs, stackInputs)
				&& getMergeStrategy() == request.getMergeStrategy();
	}
}
