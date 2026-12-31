package io.onedev.server.service;

import com.google.common.hash.Hashing;
import dev.langchain4j.model.chat.ChatModel;
import io.onedev.commons.utils.TaskLogger;
import io.onedev.server.exception.RedundantPullRequestException;
import io.onedev.server.exception.UnrelatedPullRequestHistoryException;
import io.onedev.server.git.pullrequest.PullRequestMergeResult;
import io.onedev.server.git.pullrequest.PullRequestRebase;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.model.support.pullrequest.MergePreview;
import io.onedev.server.model.support.pullrequest.PullRequestMergePlan;
import io.onedev.server.model.support.pullrequest.PullRequestStack;
import io.onedev.server.model.support.pullrequest.PullRequestStackGraph;
import io.onedev.server.search.entity.EntityQuery;
import io.onedev.server.util.ProjectAndBranch;
import io.onedev.server.util.ProjectPullRequestStatusStat;
import io.onedev.server.util.criteria.Criteria;
import io.onedev.server.web.util.StatsGroup;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.shiro.subject.Subject;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import java.io.Serializable;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

public interface PullRequestService extends EntityService<PullRequest> {

    @Nullable
    PullRequest findEffective(ProjectAndBranch target, ProjectAndBranch source);

    record BranchPair(ProjectAndBranch target, ProjectAndBranch source) {
    }

    Map<BranchPair, PullRequest> queryEffectives(Collection<BranchPair> pairs);

    @Nullable
    PullRequest findOpen(ProjectAndBranch target, ProjectAndBranch source);

    Collection<PullRequest> queryOpen(ProjectAndBranch sourceOrTarget);

    @Nullable
    PullRequest find(Project targetProject, long number);

    @Nullable
    PullRequest find(String uuid);

    /**
     * Lock and refresh a managed pull request for the rest of the caller's transaction.
     * Acquire the event-dispatch lock before entering the transaction if both are needed.
     */
    void lockForUpdate(PullRequest request);

    void discard(User user, PullRequest request, @Nullable String note);

    void reopen(User user, PullRequest request, @Nullable String note);

    /**
     * Check that the request can be opened and populate its initial update, assignees, reviewers,
     * and merge strategy. Call this before previewing the request or generating a title from its commits.
     * Repeated calls recheck eligibility and preserve draft edits.
     * @throws RedundantPullRequestException if the branches are identical, a request is already open
     *         for them, a previous request merged the same source head, or the target is up to date
     * @throws UnrelatedPullRequestHistoryException if the branches have no common history
     */
    void prepareDraft(PullRequest request);

    /** Set the draft's preview, or clear it and return the parent PR number whose preview is pending. */
    @Nullable
    Long updateDraftMergePreview(PullRequest request);

    /** Prepare and persist a new pull request. Callers may supply a fresh request or an edited draft. */
    void open(PullRequest request);

    /** Reconcile from current refs and protection rules after the calling transaction commits. */
    default void reconcileAsync(PullRequest request) {
        reconcileAsync(request, false);
    }

    /** Set refreshBuildCommit to select the current merge preview even if only the target branch advanced. */
    void reconcileAsync(PullRequest request, boolean refreshBuildCommit);

    /** Capture the pull requests, heads, targets and strategies shown for confirmation. */
    PullRequestMergePlan planMerge(PullRequest request, PullRequestStack stack);

    default String getMergePlanToken(PullRequest request) {
        return planMerge(request, getStack(request)).token();
    }

    /**
     * The caller must authorize code writes to the pull request's target project.
     * Require the captured {@link PullRequestMergePlan#token()} to match the plan after locking
     * the pull requests. Return any errors rebasing surviving stack branches after the merge.
     * Call outside a transaction so landing commits before the surviving PRs are rebased individually.
     */
    List<StackRebaseOutcome> merge(User merger, PullRequest request, @Nullable String commitMessage,
                                   String mergePlanToken, @Nullable TaskLogger taskLogger);

    PullRequestStack getStack(PullRequest request);

    /** Use the graph bound to this operation, or the cached graph for this project and session. */
    PullRequestStackGraph getStackGraph(Project project);

    void changeAutoMerge(User user, PullRequest request, boolean enabled, @Nullable String commitMessage);

    void changeAutoMergeCommitMessage(User user, PullRequest request, @Nullable String commitMessage);

    @Nullable
    MergePreview getCurrentMergePreview(PullRequest request);

    @Nullable
    PullRequest getBlockingAncestor(PullRequest request);

    /** Calculate the rebased source commit. The caller validates and publishes the ref update. */
    PullRequestMergeResult calculateSourceRebase(PullRequest request, ObjectId target, User committer);

    record RebaseResult(ObjectId sourceHead, ObjectId targetHead, PullRequestRebase.@Nullable Conflict conflict,
                        @Nullable ObjectId newHead, PullRequestRebase.@Nullable Unsupported unsupported) {

        public static RebaseResult completed(ObjectId sourceHead, ObjectId targetHead, ObjectId newHead) {
            return new RebaseResult(sourceHead, targetHead, null, newHead, null);
        }

        public static RebaseResult conflicted(ObjectId sourceHead, ObjectId targetHead,
                                              PullRequestRebase.Conflict conflict) {
            return new RebaseResult(sourceHead, targetHead, conflict, null, null);
        }

        public static RebaseResult unsupported(ObjectId sourceHead, ObjectId targetHead,
                                               PullRequestRebase.Unsupported unsupported) {
            return new RebaseResult(sourceHead, targetHead, null, null, unsupported);
        }
    }

    /** Replay all resolutions for the conflicting PR and publish its source only after a complete rebase. */
    RebaseResult resolveRebaseConflicts(User user, PullRequest request, PullRequestRebase.Input input,
                                        RebaseSelection selection);

    enum StackRebaseScope {
        SINGLE, PARENTS, SUBTREE, ENTIRE_STACK
    }

    /** The original PR and scope selected for a rebase. */
    record RebaseSelection(Long selectedRequestId, StackRebaseScope scope) {}

    /** Outdated requests need a rebase independently of any planned parent rewrite. */
    record StackRebasePlan(Long projectId, Long selectedRequestId, StackRebaseScope scope,
                           Set<Long> outdatedRequestIds, List<Step> members, List<Step> steps,
                           List<BranchError> branchErrors) implements Serializable {

        public StackRebasePlan {
            outdatedRequestIds = Set.copyOf(outdatedRequestIds);
            members = List.copyOf(members);
            steps = List.copyOf(steps);
            branchErrors = List.copyOf(branchErrors);
        }

        public record BranchError(Long requestNumber, String branch, String code) implements Serializable {}

        /** A tip can be absent during reconciliation. Only complete snapshots have a token. */
        public record Step(Long requestId, Long requestNumber, @Nullable Long updateId, String source, String target,
                           @Nullable ObjectId sourceTip, @Nullable ObjectId targetTip)
                implements Serializable {
        }

        /** Include unscheduled branches, even for an empty plan. Git ref names cannot contain NUL. */
        public String token() {
            var hash = Hashing.sha256().newHasher().putUnencodedChars("rebase")
                    .putLong(projectId).putLong(selectedRequestId).putUnencodedChars(scope.name()).putChar('\0')
                    .putInt(members.size());
            for (var member : members) {
                hash.putLong(member.requestId()).putLong(member.updateId())
                        .putUnencodedChars(member.source()).putChar('\0')
                        .putUnencodedChars(member.target()).putChar('\0')
                        .putUnencodedChars(member.sourceTip().name()).putUnencodedChars(member.targetTip().name());
            }
            for (var step : steps)
                hash.putLong(step.requestId());
            return hash.hash().toString();
        }
    }

    record StackRebaseOutcome(StackRebasePlan.Step step, @Nullable ObjectId newHead, @Nullable String reason,
                              @Nullable String message, @Nullable Long blockingParentNumber,
                              PullRequestMergeResult.@Nullable Failure conflict, @Nullable RebaseResult failureDetails) {

        public static StackRebaseOutcome success(StackRebasePlan.Step step, ObjectId newHead) {
            return new StackRebaseOutcome(step, newHead, null, null, null, null, null);
        }

        public static StackRebaseOutcome skipped(StackRebasePlan.Step step, Long blockingParentNumber) {
            return new StackRebaseOutcome(step, null, "BLOCKED_BY_PARENT", null, blockingParentNumber, null, null);
        }

        public static StackRebaseOutcome failure(StackRebasePlan.Step step, String reason, String message,
                                                 @Nullable RebaseResult failureDetails, boolean retainResolution) {
            // Keep a bounded path sample for every conflicting branch, but only one set of file contents.
            PullRequestMergeResult.Failure conflict = null;
            if (failureDetails != null && failureDetails.conflict() != null) {
                conflict = PullRequestMergeResult.failed(PullRequestMergeResult.Cause.REPLAY_CONFLICT, null,
                        failureDetails.conflict().files().keySet()).failure();
                if (!retainResolution)
                    failureDetails = null;
            }
            return new StackRebaseOutcome(step, null, reason, message, null, conflict, failureDetails);
        }

        public boolean failed() {
            return newHead == null && blockingParentNumber == null;
        }

        public String describeFailure() {
            return step.source() + " onto " + step.target() + ": " + message;
        }
    }

    StackRebasePlan planStackRebase(PullRequest request, StackRebaseScope scope);

    /**
     * Call outside a transaction so each PR's rebase commits and releases its lock before the next step.
     * Only the first editable conflict includes file contents in its failure details.
     */
    List<StackRebaseOutcome> rebaseStack(User user, StackRebasePlan plan, @Nullable TaskLogger taskLogger);

    void delete(PullRequest request);

    void deleteSourceBranch(User user, PullRequest request, @Nullable String note);

	void restoreSourceBranch(User user, PullRequest request, @Nullable String note);

	List<PullRequest> query(Subject subject, @Nullable Project targetProject, 
            EntityQuery<PullRequest> query, boolean loadExtraInfo, 
            int firstResult, int maxResults);

	int count(Subject subject, @Nullable Project targetProject, @Nullable Criteria<PullRequest> criteria);

	void delete(Collection<PullRequest> requests, Project project);

	List<ProjectPullRequestStatusStat> queryStatusStats(Collection<Project> projects);

	Map<Integer, Integer> queryDurationStats(Project project,
            @Nullable Criteria<PullRequest> criteria, @Nullable Date startDate, @Nullable Date endDate, 
            StatsGroup statsGroup);

	Map<Integer, Pair<Integer, Integer>> queryFrequencyStats(Project project,
            @Nullable Criteria<PullRequest> criteria, @Nullable Date startDate, @Nullable Date endDate, 
            StatsGroup statsGroup);

	List<PullRequest> query(User submitter, Date fromDate, Date toDate);

    Collection<Long> getTargetProjectIds();

	List<PullRequest> queryAfter(Long projectId, Long afterRequestId, int count);

    Pair<String, String> suggestTitleAndDescription(PullRequest request, ChatModel chatModel, 
            boolean suggestTitle, boolean suggestDescription);

}
