package io.onedev.server.git.service;

import io.onedev.commons.utils.LinearRange;
import io.onedev.server.git.*;
import io.onedev.server.git.command.LogCommand;
import io.onedev.server.git.command.LogCommit;
import io.onedev.server.git.command.RevListOptions;
import io.onedev.server.git.pullrequest.ComparisonBase;
import io.onedev.server.git.pullrequest.PullRequestMergeResult;
import io.onedev.server.git.pullrequest.PullRequestRebase;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.model.support.pullrequest.MergeStrategy;
import io.onedev.server.model.support.code.BranchProtection;
import org.eclipse.jgit.lib.AnyObjectId;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.revwalk.RevCommit;

import org.jspecify.annotations.Nullable;
import java.io.Serializable;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public interface GitService {

	@Nullable
	String getDefaultBranch(Project project);
	
	void setDefaultBranch(Project project, String defaultBranch);
	
	@Nullable
	ObjectId resolve(Project project, String revision, boolean errorIfInvalid);
	
	@Nullable
	RevCommit getCommit(Project project, ObjectId revId);
	
	List<RevCommit> getCommits(Project project, List<ObjectId> revIds);
	
	int getMode(Project project, ObjectId revId, String path);

	/** Returns an existing branch with the same name, a parent path, or a child path. */
	@Nullable
	String findBranchConflict(Project project, String branchName);
	
	ObjectId createBranch(Project project, String branchName, String branchRevision);
	
	TaggingResult createTag(Project project, String tagName, String tagRevision,
			PersonIdent taggerIdent, @Nullable String tagMessage, boolean signRequired);

	ObjectId revert(Project project, ObjectId revertCommitId, ObjectId targetCommitId,
					String commitMessage, PersonIdent committer);

	ObjectId cherryPick(Project project, ObjectId cherryPickCommitId, ObjectId targetCommitId,
						String commitMessage, PersonIdent committer);

	int countRefs(Long projectId, String prefix);

	@Nullable
	String getClosestPath(Project project, ObjectId revId, String path);
	
	List<RefFacade> getCommitRefs(Project project, String prefix);

	RefFacade getRef(Project project, String revision);
	
	void deleteBranch(Project project, String branchName);
	
	void deleteTag(Project project, String tagName);
	
	void fetch(Project targetProject, Project sourceProject, String... refSpecs);
	
	void push(Project sourceProject, String sourceRev, 
			  Project targetProject, String targetRev);

	/**
	 * Copies a commit and its LFS objects to the target repository without opening a database session.
	 * Uses {@code lfsBaseRef} in the target repository only to determine which LFS objects to transfer.
	 * Leaves all branches and other refs unchanged.
	 */
	void copyCommit(Long sourceProjectId, String sourceRef, Long targetProjectId, String lfsBaseRef, ObjectId commitId);
	
	void updateRef(Project project, String refName, ObjectId newObjectId, 
			@Nullable ObjectId expectedOldObjectId);

	/**
	 * Publishes updates in one ref transaction after verifying all expected tips, including read-only refs.
	 * Zero means a missing ref or deletion. The caller publishes branch events after its database changes commit.
	 * With noWait, a busy branch raises an ExplicitException immediately. Stale tips still return false.
	 */
	boolean updateRefsAtomically(Project project, Map<String, ObjectId> expectedTips, Map<String, ObjectId> updates,
								 boolean noWait);
	
	<T extends Serializable> Collection<T> filterParents(Project project,  
			ObjectId commitId, Map<ObjectId, T> values, int limit);
	
	List<RevCommit> sortValidCommits(Project project, Collection<ObjectId> commitIds);
	
	List<String> revList(Project project, RevListOptions options);
	
	List<LogCommit> log(Project project, RevListOptions options, EnumSet<LogCommand.Field> fields);
	
	/**
	 * Commit edits as the user after checking branch protection against the resulting commit.
	 * The caller must authorize code writes to the project.
	 * Use the zero id for the first commit on a new branch.
	 */
	ObjectId commit(User user, Project project, BlobEdits blobEdits, String refName,
			ObjectId expectedOldCommitId, String commitMessage);

	ObjectId commit(Project project, BlobEdits blobEdits, String refName, 
			ObjectId expectedOldCommitId, ObjectId parentCommitId, 
			PersonIdent authorAndCommitter, String commitMessage, 
			boolean signRequired);

	@Nullable
	PathChange getPathChange(Project project, ObjectId oldRevId, ObjectId newRevId, 
			String path);
	
	@Nullable
	Blob getBlob(Project project, ObjectId revId, String path);
	
	@Nullable
	BlobIdent getBlobIdent(Project project, ObjectId revId, String path);
	
	void deleteRefs(Project project, Collection<String> refs);
	
	boolean isMergedInto(Project project, @Nullable Map<String, String> gitEnvs, 
			ObjectId base, ObjectId tip);

	/** Caches branch tips on the project and returns sources that lack their target tip when both branches exist. */
	Set<String> getOutdatedBranches(Project project, Map<String, String> targetsBySource);

	@Nullable ComparisonBase getComparisonBase(Project project, Project sourceProject, ObjectId source, ObjectId target,
											 Collection<ObjectId> recordedTips);

	ComparisonBase getIncrementalComparisonBase(Project project, ObjectId oldBase, ObjectId oldHead, ObjectId newBase);

	PullRequestMergeResult calculatePullRequestMerge(Project project, MergeStrategy strategy, ComparisonBase base,
			ObjectId source, ObjectId destination, Collection<ObjectId> excluded,
			PersonIdent author, PersonIdent committer, String message, boolean sign);

	PullRequestRebase calculatePullRequestRebaseWithResolutions(Project project, ComparisonBase base,
			ObjectId source, ObjectId target, Collection<ObjectId> excludedTargetTips, PersonIdent committer,
			String tokenContext, PullRequestRebase.Input input);

	boolean isPullRequestSourceTreeUpToDate(Project project, ObjectId base, ObjectId source, ObjectId target);

	/**
	 * Materialize the preview on the landed target. Supply a commit message for a merge or squash.
	 * A rebase preserves each replayed commit's message. The caller publishes the resulting commit.
	 */
	ObjectId materializeMergePreview(Project project, MergeStrategy strategy, ObjectId preview, ObjectId previewTarget,
			ObjectId landedTarget, ObjectId source, PersonIdent committer, @Nullable String commitMessage);

	ObjectId amendCommits(Project project, ObjectId startCommitId, ObjectId endCommitId, 
			String oldCommitterName, PersonIdent newCommitter);

	ObjectId amendCommit(Project project, ObjectId commitId, @Nullable PersonIdent author, 
			PersonIdent committer, String commitMessage);
	
	List<RevCommit> getReachableCommits(Project project, Collection<ObjectId> startCommitIds, 
			Collection<ObjectId> uninterestingCommitIds);
	
	Collection<String> getChangedFiles(Project project, ObjectId oldCommitId, ObjectId newCommitId, 
			@Nullable Map<String, String> gitEnvs);

	/** A null base uses the ancestry of that head and the target, with an empty tree for unrelated histories. */
	Collection<String> getChangedFilesAfterMerge(Project project, @Nullable ObjectId oldBase, ObjectId oldHead,
			@Nullable ObjectId newBase, ObjectId newHead, ObjectId target);

	@Nullable
	ObjectId getMergeBase(Project project1, ObjectId commitId1, Project project2, ObjectId commitId2);
	
	boolean hasObjects(Project project, ObjectId... objIds);

	Collection<ObjectId> filterNonExistants(Project project, Collection<ObjectId> objIds);
	
	List<BlobIdent> getChildren(Project project, ObjectId revId, @Nullable String path, 
			BlobIdentFilter filter, boolean expandSingle);
	
	LastCommitsOfChildren getLastCommitsOfChildren(Project project, ObjectId revId, 
			@Nullable String path);
	
	List<DiffEntryFacade> diff(Project project, AnyObjectId oldRevId, AnyObjectId newRevId);

	String getPatch(Project project, AnyObjectId oldRevId, AnyObjectId newRevId);

	String getPatch(Project project, AnyObjectId oldRevId, AnyObjectId newRevId, @Nullable String excludedFiles);

	Map<ObjectId, AheadBehind> getAheadBehinds(Project project, ObjectId baseId, 
			Collection<ObjectId> compareIds);
	
	Collection<BlameBlock> blame(Project project, ObjectId revId, String file, 
			@Nullable LinearRange range);
	
	byte[] getRawCommit(Project project, ObjectId revId, Map<String, String> envs);

	@Nullable
	CommitMessageError checkCommitMessages(BranchProtection protection, Project project,
										   ObjectId oldId, ObjectId newId, Map<String, String> envs);

	byte @Nullable [] getRawTag(Project project, ObjectId tagId, Map<String, String> envs);
	
}
