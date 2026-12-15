package io.onedev.server.service;

import dev.langchain4j.model.chat.ChatModel;
import io.onedev.commons.utils.TaskLogger;
import io.onedev.server.exception.RedundantPullRequestException;
import io.onedev.server.exception.UnrelatedPullRequestHistoryException;
import io.onedev.server.git.PullRequestMergeResult;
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

public interface PullRequestService extends EntityService<PullRequest> {

    @Nullable
    PullRequest findEffective(ProjectAndBranch target, ProjectAndBranch source);

    record BranchPair(ProjectAndBranch target, ProjectAndBranch source) {
    }

    Map<BranchPair, PullRequest> queryEffectives(Collection<BranchPair> pairs);

    @Nullable
    PullRequest findOpen(ProjectAndBranch target, ProjectAndBranch source);

    Collection<PullRequest> queryOpenTo(ProjectAndBranch target);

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

    /** Merge the current state and return any errors rebasing surviving stack branches after the merge. */
    default List<String> merge(Subject subject, PullRequest request, @Nullable String commitMessage) {
        return merge(subject, request, commitMessage, null, null);
    }

    /**
     * Reject the merge if the supplied plan has changed by the time the pull requests are locked.
     * Call outside a transaction so landing commits before the surviving PRs are rebased individually.
     */
    List<String> merge(Subject subject, PullRequest request, @Nullable String commitMessage,
                       @Nullable PullRequestMergePlan expectedPlan, @Nullable TaskLogger taskLogger);

    PullRequestStack getStack(PullRequest request);

    /** Use the graph bound to this operation, or the cached graph for this project and session. */
    PullRequestStackGraph getStackGraph(Project project);

    void changeAutoMerge(Subject subject, PullRequest request, boolean enabled, @Nullable String commitMessage);

    void changeAutoMergeCommitMessage(Subject subject, PullRequest request, @Nullable String commitMessage);

    @Nullable
    MergePreview getCurrentMergePreview(PullRequest request);

    @Nullable
    PullRequest getBlockingAncestor(PullRequest request);

    /** Calculate the source merge commit. The caller validates and publishes the ref update. */
    PullRequestMergeResult calculateSourceMerge(PullRequest request, ObjectId target, User committer, String message);

    /** Calculate the rebased source commit. The caller validates and publishes the ref update. */
    PullRequestMergeResult calculateSourceRebase(PullRequest request, ObjectId target, User committer);

    record StackRebasePlan(Long projectId, List<Step> steps) implements Serializable {

        public StackRebasePlan {
            steps = List.copyOf(steps);
        }

        public record Step(Long requestId, String source, String target,
                           @Nullable ObjectId sourceTip, @Nullable ObjectId targetTip)
                implements Serializable {
        }
    }

    StackRebasePlan planStackRebase(PullRequest request);

    /**
     * Call outside a transaction so each PR's rebase commits and releases its lock before the next step.
     */
    List<String> rebaseStack(Subject subject, StackRebasePlan plan, @Nullable TaskLogger taskLogger);

    void delete(PullRequest request);

    void deleteSourceBranch(User user, PullRequest request, @Nullable String note);

	void restoreSourceBranch(User user, PullRequest request, @Nullable String note);

	List<PullRequest> query(Subject subject, @Nullable Project targetProject, 
            EntityQuery<PullRequest> query, boolean loadExtraInfo, 
            int firstResult, int maxResults);

	int count(Subject subject, @Nullable Project targetProject, @Nullable Criteria<PullRequest> criteria);

	void delete(Collection<PullRequest> requests, Project project);

	List<ProjectPullRequestStatusStat> queryStatusStats(Collection<Project> projects);

	Map<Integer, Integer> queryDurationStats(Subject subject, Project project, 
            @Nullable Criteria<PullRequest> criteria, @Nullable Date startDate, @Nullable Date endDate, 
            StatsGroup statsGroup);

	Map<Integer, Pair<Integer, Integer>> queryFrequencyStats(Subject subject, Project project,
            @Nullable Criteria<PullRequest> criteria, @Nullable Date startDate, @Nullable Date endDate, 
            StatsGroup statsGroup);

	List<PullRequest> query(User submitter, Date fromDate, Date toDate);

    Collection<Long> getTargetProjectIds();

	List<PullRequest> queryAfter(Long projectId, Long afterRequestId, int count);

    Pair<String, String> suggestTitleAndDescription(PullRequest request, ChatModel chatModel, 
            boolean suggestTitle, boolean suggestDescription);

}
