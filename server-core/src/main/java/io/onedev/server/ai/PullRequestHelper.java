package io.onedev.server.ai;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import io.onedev.server.model.*;
import io.onedev.server.model.support.CompareContext;
import io.onedev.server.model.support.pullrequest.PullRequestMergePlan;
import io.onedev.server.model.support.pullrequest.PullRequestStack;
import org.eclipse.jgit.lib.ObjectId;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.OneDev;
import io.onedev.server.entityreference.EntityReference;
import io.onedev.server.entityreference.PullRequestReference;
import io.onedev.server.exception.HttpResponseAwareException;
import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.exception.NotFoundException;
import io.onedev.server.git.BlobIdent;
import io.onedev.server.model.support.Mark;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.diff.WhitespaceOption;
import org.jspecify.annotations.Nullable;

public class PullRequestHelper {
    
    private static ObjectMapper getObjectMapper() {
        return OneDev.getInstance(ObjectMapper.class);
    }

    private static UrlService getUrlService() {
        return OneDev.getInstance(UrlService.class);
    }

    public static Map<String, Object> getIdentity(PullRequest pullRequest) {
        return Map.of(
            "id", pullRequest.getId(),
            "number", pullRequest.getNumber(),
            "reference", pullRequest.getReference().toString(),
            "link", getUrlService().urlFor(pullRequest, true));
    }

    public static Map<String, Object> getSummary(PullRequest pullRequest) {
        var typeReference = new TypeReference<LinkedHashMap<String, Object>>() {};
        var summary = getObjectMapper().convertValue(pullRequest, typeReference);
        summary.remove("id");
        summary.remove("uuid");
        summary.remove("buildCommitHash");
        summary.remove("buildCommitContributingBranches");
        summary.remove("submitTimeGroups");
        summary.remove("closeTimeGroups");
        summary.remove("reconciliationError");
        summary.remove("numberScopeId");
        summary.put("reference", pullRequest.getReference().toString());
        summary.remove("submitterId");
        summary.put("submitter", pullRequest.getSubmitter().getName());
        summary.put("targetProject", pullRequest.getTarget().getProject().getPath());
        if (pullRequest.getSourceProject() != null)
            summary.put("sourceProject", pullRequest.getSourceProject().getPath());
        summary.remove("codeCommentsUpdateDate");
        summary.remove("lastActivity");
        summary.put("lastActivityDate", pullRequest.getLastActivity().getDate());
        summary.entrySet().removeIf(entry -> entry.getKey().endsWith("Count"));
        return summary;
    }

    public static Map<String, Object> getDetail(PullRequest pullRequest) {
        var data = getSummary(pullRequest);
        var open = pullRequest.isOpen();
        if (open) {
            data.put("targetHeadCommitHash", checkBranchHeads(pullRequest).name());
            var service = OneDev.getInstance(PullRequestService.class);
            var stack = service.getStack(pullRequest);
            var plan = service.planMerge(pullRequest, stack);
            data.put("mergePlanToken", plan.token());
            if (stack.isStacked() || stack.hasErrors()) {
                var summary = getStackSummary(pullRequest.getProject(), stack, plan);
                summary.put("blockingAncestor", getBlockingAncestorReference(pullRequest));
                data.put("stack", summary);
            }
            var mergeError = pullRequest.checkMergeCondition();
            var mergeStatus = mergeError != null ? mergeError : "ready to merge";
            data.put("status", PullRequest.Status.OPEN.name() + " (" + mergeStatus + ")");
        }
        var preview = open ? pullRequest.getCurrentMergePreview() : null;
        data.put("hasMergeConflicts", preview != null && preview.getMergeCommitHash() == null);
        var updates = new ArrayList<Map<String, Object>>();
        for (var update : pullRequest.getSortedUpdates()) {
            updates.add(Map.of(
                    "number", updates.size() + 1,
                    "date", update.getDate(),
                    "headCommitHash", update.getHeadCommitHash(),
                    "targetHeadCommitHash", update.getTargetHeadCommitHash()));
        }
        data.put("updates", updates);
        data.put("baseCommitHash", pullRequest.getComparisonBase().commit().name());
        data.put("headCommitHash", pullRequest.getLatestUpdate().getHeadCommitHash());
        data.put("assignees", pullRequest.getAssignees().stream().map(User::getName).collect(Collectors.toList()));
        data.put("reviews", getReviewSummaries(pullRequest));
        var builds = new ArrayList<String>();
        for (var build : pullRequest.getCurrentBuilds()) {
            builds.add(build.getReference().toString() + " (job: " + build.getJobName() + ", status: " + build.getStatus() + ")");
        }
        data.put("builds", builds);
        data.put("labels", pullRequest.getLabels().stream().map(it->it.getSpec().getName()).collect(Collectors.toList()));
        data.put("link", getUrlService().urlFor(pullRequest, true));

        return data;
    }

    private static List<Map<String, Object>> getReviewSummaries(PullRequest pullRequest) {
        var reviews = new ArrayList<Map<String, Object>>();
        for (var review : pullRequest.getReviews()) {
            if (review.getStatus() == PullRequestReview.Status.EXCLUDED)
                continue;
            var reviewMap = new HashMap<String, Object>();
            reviewMap.put("reviewer", review.getUser().getName());
            reviewMap.put("status", review.getStatus());
            var updateNumber = review.getUpdateNumber();
            if (updateNumber != null)
                reviewMap.put("updateNumber", updateNumber);
            reviews.add(reviewMap);
        }
        return reviews;
    }

    private static ObjectId checkBranchHeads(PullRequest request) {
        var targetHead = request.getTarget().getObjectId(false);
        if (targetHead == null)
            throw branchError(request.getReference(), request.getTargetBranch(), "MISSING_BRANCH");

        var sourceHead = request.getSourceHead();
        if (sourceHead == null)
            throw branchError(request.getReference(), request.getSourceBranch(), "MISSING_BRANCH");
        if (!request.getLatestUpdate().getHeadCommitId().equals(sourceHead))
            throw branchError(request.getReference(), request.getSourceBranch(), "PENDING_PR_UPDATE");

        return targetHead;
    }

    static HttpResponseAwareException branchError(EntityReference reference, String branch, String code) {
        return new HttpResponseAwareException(409, Map.of("code", code, "reference", reference.toString(), "branch", branch));
    }

    private static @Nullable String getBlockingAncestorReference(PullRequest request) {
        var blocker = request.getBlockingAncestor();
        return blocker != null ? blocker.getReference().toString() : null;
    }

    static List<Map<String, Object>> getStackErrors(Project project, PullRequestStack stack) {
        return stack.errors().stream().map(error -> Map.<String, Object>of(
                "message", error.message(),
                "references", error.nodes().stream().map(node -> new PullRequestReference(project, node.number()).toString()).toList(),
                "branches", error.nodes().stream().map(node -> Map.of("source", node.source(), "target", node.target())).toList()
        )).toList();
    }

    private static Map<String, Object> getStackSummary(Project project, PullRequestStack stack, PullRequestMergePlan plan) {
        var data = new LinkedHashMap<String, Object>();
        data.put("trunk", stack.trunk());
        data.put("errors", getStackErrors(project, stack));
        if (!stack.hasErrors()) {
            var referencesById = stack.members().stream().collect(Collectors.toMap(PullRequestStack.Node::id,
                    node -> new PullRequestReference(project, node.number()).toString()));
            var mergePath = plan.layers().stream().map(PullRequestMergePlan.Layer::requestId).toList();
            data.put("mergePath", mergePath.stream().map(referencesById::get).toList());
            var mergePathIds = Set.copyOf(mergePath);
            data.put("remaining", stack.members().stream().filter(node -> !mergePathIds.contains(node.id()))
                    .map(node -> referencesById.get(node.id())).toList());
        }
        return data;
    }

    static Map<String, Object> getStackSnapshot(PullRequest selected, PullRequestStack stack) {
        var service = OneDev.getInstance(PullRequestService.class);
        var project = selected.getProject();
        var data = getStackSummary(project, stack, service.planMerge(selected, stack));
        data.put("project", project.getPath());
        data.put("selected", selected.getReference().toString());
        data.put("state", stack.hasErrors() ? "INVALID" : stack.isStacked() ? "STACKED" : "SINGLE");
        var members = new ArrayList<Map<String, Object>>();
        if (!stack.hasErrors()) {
            for (var node : stack.members()) {
                var request = service.load(node.id());
                var targetHead = checkBranchHeads(request);
                if (members.isEmpty())
                    data.put("trunkHead", targetHead.name());
                var member = new LinkedHashMap<String, Object>();
                member.put("reference", request.getReference().toString());
                member.put("title", request.getTitle());
                member.put("sourceBranch", node.source());
                member.put("targetBranch", node.target());
                member.put("headCommitHash", request.getLatestUpdate().getHeadCommitHash());
                member.put("sourceOutdated", request.isSourceOutdated());
                member.put("mergeBlocker", request.checkMergeCondition());
                member.put("blockingAncestor", getBlockingAncestorReference(request));
                members.add(member);
            }
        }
        data.put("members", members);
        return data;
    }

    public static List<Map<String, Object>> getBuilds(PullRequest pullRequest) {
        var builds = new ArrayList<Map<String, Object>>();
        for (Build build : pullRequest.getCurrentBuilds()) {
            var summary = BuildHelper.getSummary(build);
            summary.put("link", getUrlService().urlFor(build, true));
            builds.add(summary);
        }
        return builds;
    }

    public static List<Map<String, Object>> getComments(PullRequest pullRequest, @Nullable User ai) {
        return pullRequest.getComments().stream().sorted(Comparator.comparing(PullRequestComment::getId))
                .map(comment -> CommentHelper.getDetail(comment, ai)).toList();
    }

    static CodeComment addCodeComment(PullRequest pullRequest, User user, @Nullable Integer updateNumber, String filePath,
            int fromLineNumber, int toLineNumber, boolean draft, TodPost post) {
        if (fromLineNumber <= 0)
            throw new NotAcceptableException("'fromLineNumber' must be greater than 0");
        if (fromLineNumber > toLineNumber)
            throw new NotAcceptableException("'fromLineNumber' must be less than or equal to 'toLineNumber'");

        var project = pullRequest.getProject();

        var comparison = pullRequest.getUpdateComparison(0,
                updateNumber != null ? updateNumber : pullRequest.getUpdates().size());
        var newCommitHash = comparison.newCommitHash();
        var newBlobIdent = new BlobIdent(newCommitHash, filePath);
        var lines = project.readLines(newBlobIdent, WhitespaceOption.DO_NOT_IGNORE, false);
        if (lines == null)
            throw new NotFoundException("File not found or not a text file in head commit: " + filePath);
        if (toLineNumber > lines.size())
            throw new NotAcceptableException("'toLineNumber' must not exceed number of lines in the file");

        var range = new PlanarRange(fromLineNumber - 1, 0, toLineNumber - 1, lines.get(toLineNumber - 1).length());
        var comment = new CodeComment();
        comment.setProject(project);
        comment.setUser(user);
        comment.setDraft(draft);

        var mark = new Mark();
        mark.setCommitHash(newCommitHash);
        mark.setPath(filePath);
        mark.setRange(range);
        comment.setMark(mark);
        comment.setRequest(pullRequest);

        var compareContext = new CompareContext();
        // Unchanged files have no diff entry, so open them in the source view at the selected head.
        var changedFiles = project.getChangedFiles(comparison.base().commit(), ObjectId.fromString(newCommitHash));
        compareContext.setOldCommitHash(changedFiles.contains(filePath) ? comparison.oldCommitHash() : newCommitHash);
        compareContext.setNewCommitHash(newCommitHash);
        comment.setCompareContext(compareContext);

        comment.setContent(post.comment(comment, null, CodeComment.MAX_CONTENT_LEN));
        OneDev.getInstance(CodeCommentService.class).create(comment);
        return comment;
    }

    public static List<Map<String, Object>> getCodeComments(PullRequest pullRequest, @Nullable User ai) {
        var codeComments = new ArrayList<Map<String, Object>>();
        for (var comment : pullRequest.getVisibleCodeComments(null)) {
            var data = new LinkedHashMap<String, Object>();
            data.put("id", comment.getId());
            CodeCommentHelper.putLocation(data, comment.getMark());
            CommentHelper.putAuthorInfo(data, comment.getUser(), ai);
            data.put("date", comment.getCreateDate());
            data.put("content", comment.getContent());
            data.put("resolved", comment.isResolved());
            data.put("replies", CodeCommentHelper.getReplies(comment, ai));
            codeComments.add(data);
        }
        return codeComments;
    }

}
