package io.onedev.server.ai;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import io.onedev.server.model.*;
import io.onedev.server.model.support.CompareContext;
import org.eclipse.jgit.lib.FileMode;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.OneDev;
import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.exception.NotFoundException;
import io.onedev.server.git.BlobIdent;
import io.onedev.server.model.support.Mark;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.diff.WhitespaceOption;
import io.onedev.server.util.patternset.PatternSet;
import org.jspecify.annotations.Nullable;

public class PullRequestHelper {
    
    private static ObjectMapper getObjectMapper() {
        return OneDev.getInstance(ObjectMapper.class);
    }

    private static UrlService getUrlService() {
        return OneDev.getInstance(UrlService.class);
    }

    public static Map<String, Object> getIdentity(@Nullable Project currentProject, PullRequest pullRequest) {
        return Map.of(
            "id", pullRequest.getId(),
            "number", pullRequest.getNumber(),
            "reference", pullRequest.getReference().toString(currentProject),
            "link", getUrlService().urlFor(pullRequest, true));
    }

    public static Map<String, Object> getSummary(@Nullable Project currentProject, PullRequest pullRequest) {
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
        summary.put("reference", pullRequest.getReference().toString(currentProject));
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

    public static Map<String, Object> getDetail(@Nullable Project currentProject, PullRequest pullRequest) {
        var data = getSummary(currentProject, pullRequest);
        var open = pullRequest.isOpen();
        if (open) {
            var mergeError = pullRequest.checkMergeCondition();
            var mergeStatus = mergeError != null ? mergeError : "ready to merge";
            data.put("status", PullRequest.Status.OPEN.name() + " (" + mergeStatus + ")");
        }
        var preview = open ? pullRequest.getCurrentMergePreview() : null;
        data.put("hasMergeConflicts", preview != null && preview.getMergeCommitHash() == null);
        data.put("updates", pullRequest.getSortedUpdates().stream().map(update -> Map.of(
                "id", update.getId(),
                "date", update.getDate(),
                "headCommitHash", update.getHeadCommitHash(),
                "targetHeadCommitHash", update.getTargetHeadCommitHash())).toList());
        data.put("baseCommitHash", pullRequest.getComparisonBase().commit().name());
        data.put("headCommitHash", pullRequest.getLatestUpdate().getHeadCommitHash());
        var excludedFiles = pullRequest.getProject().findExcludedAiReviewFiles();
        if (excludedFiles != null) {
            var rules = PatternSet.parse(excludedFiles);
            data.put("reviewExclusions", Map.of(
                    "patterns", rules.getIncludes().isEmpty() ? List.of("**") : rules.getIncludes(),
                    "exceptions", rules.getExcludes()));
        }
        data.put("assignees", pullRequest.getAssignees().stream().map(User::getName).collect(Collectors.toList()));
        var reviews = new ArrayList<Map<String, Object>>();
        for (var review : pullRequest.getReviews()) {
            if (review.getStatus() == PullRequestReview.Status.EXCLUDED)
                continue;
            var reviewMap = new HashMap<String, Object>();
            reviewMap.put("reviewer", review.getUser().getName());
            reviewMap.put("status", review.getStatus());
            var reviewedUpdate = review.getUpdate();
            if (reviewedUpdate != null) {
                reviewMap.put("reviewedUpdateId", reviewedUpdate.getId());
                reviewMap.put("reviewedCommitHash", reviewedUpdate.getHeadCommitHash());
            }
            reviews.add(reviewMap);
        }        
        data.put("reviews", reviews);
        var builds = new ArrayList<String>();
        for (var build : pullRequest.getCurrentBuilds()) {
            builds.add(build.getReference().toString(currentProject) + " (job: " + build.getJobName() + ", status: " + build.getStatus() + ")");
        }
        data.put("builds", builds);
        data.put("labels", pullRequest.getLabels().stream().map(it->it.getSpec().getName()).collect(Collectors.toList()));
        data.put("link", getUrlService().urlFor(pullRequest, true));

        return data;
    }

    public static List<Map<String, Object>> getBuilds(@Nullable Project currentProject, PullRequest pullRequest) {
        var builds = new ArrayList<Map<String, Object>>();
        for (Build build : pullRequest.getCurrentBuilds()) {
            var summary = BuildHelper.getSummary(currentProject, build);
            summary.put("link", getUrlService().urlFor(build, true));
            builds.add(summary);
        }
        return builds;
    }

    public static List<Map<String, Object>> getComments(PullRequest pullRequest, @Nullable User ai) {
        return pullRequest.getComments().stream().sorted(Comparator.comparing(PullRequestComment::getId))
                .map(comment -> CommentHelper.getDetail(comment, ai)).toList();
    }

    static CodeComment addCodeComment(PullRequest pullRequest, User user, String filePath,
            int fromLineNumber, int toLineNumber, TodPost post) {
        if (fromLineNumber <= 0)
            throw new NotAcceptableException("'fromLineNumber' must be greater than 0");
        if (fromLineNumber > toLineNumber)
            throw new NotAcceptableException("'fromLineNumber' must be less than or equal to 'toLineNumber'");

        var project = pullRequest.getProject();

        var newCommitId = pullRequest.getLatestUpdate().getHeadCommitId();

        var newBlobIdent = new BlobIdent(newCommitId.name(), filePath, FileMode.REGULAR_FILE.getBits());
        var lines = project.readLines(newBlobIdent, WhitespaceOption.DO_NOT_IGNORE, false);
        if (lines == null)
            throw new NotFoundException("File not found or not a text file in head commit: " + filePath);
        if (toLineNumber > lines.size())
            throw new NotAcceptableException("'toLineNumber' must not exceed number of lines in the file");

        var range = new PlanarRange(fromLineNumber - 1, 0, toLineNumber - 1, lines.get(toLineNumber - 1).length());
        var comment = new CodeComment();
        comment.setProject(project);
        comment.setUser(user);

        var mark = new Mark();
        mark.setCommitHash(newCommitId.name());
        mark.setPath(filePath);
        mark.setRange(range);
        comment.setMark(mark);

        var compareContext = new CompareContext();
        compareContext.setPullRequest(pullRequest);
        // Unchanged files have no diff entry, so open them in the source view at the head.
        var oldCommitId = pullRequest.getChangedFiles().contains(filePath)
                ? pullRequest.getComparisonBase().commit() : newCommitId;
        compareContext.setOldCommitHash(oldCommitId.name());
        compareContext.setNewCommitHash(newCommitId.name());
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
