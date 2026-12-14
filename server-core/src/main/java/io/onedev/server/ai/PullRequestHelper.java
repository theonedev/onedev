package io.onedev.server.ai;

import java.io.Serial;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import io.onedev.server.model.*;
import io.onedev.server.model.support.CompareContext;
import org.apache.commons.lang3.tuple.ImmutablePair;
import org.apache.commons.lang3.tuple.Pair;
import org.eclipse.jgit.diff.DiffEntry.ChangeType;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.OneDev;
import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.exception.NotFoundException;
import io.onedev.server.git.BlobChange;
import io.onedev.server.git.BlobIdent;
import io.onedev.server.git.GitUtils;
import io.onedev.server.git.service.GitService;
import io.onedev.server.model.support.Mark;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.diff.DiffUtils;
import io.onedev.server.util.diff.WhitespaceOption;
import io.onedev.server.web.util.DiffPlanarRange;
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
        data.put("latestUpdateId", pullRequest.getLatestUpdate().getId());
        data.put("headCommitHash", pullRequest.getLatestUpdate().getHeadCommitHash());
        data.put("assignees", pullRequest.getAssignees().stream().map(User::getName).collect(Collectors.toList()));
        var reviews = new ArrayList<Map<String, Object>>();
        for (var review : pullRequest.getReviews()) {
            if (review.getStatus() == PullRequestReview.Status.EXCLUDED)
                continue;
            var reviewMap = new HashMap<String, Object>();
            reviewMap.put("reviewer", review.getUser().getName());
            reviewMap.put("status", review.getStatus());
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

    public static List<Map<String, Object>> getComments(PullRequest pullRequest) {
        var comments = new ArrayList<Map<String, Object>>();
        pullRequest.getComments().stream().sorted(Comparator.comparing(PullRequestComment::getId)).forEach(comment -> {
            var commentMap = new HashMap<String, Object>();
            commentMap.put("id", comment.getId());
            commentMap.put("user", comment.getUser().getName());
            commentMap.put("date", comment.getDate());
            commentMap.put("content", comment.getContent());
            comments.add(commentMap);
        });
        return comments;
    }

    static CodeComment addCodeComment(PullRequest pullRequest, User user, String filePath,
            int fromLineNumber, int toLineNumber, TodPost post) {
        if (fromLineNumber <= 0)
            throw new NotAcceptableException("'fromLineNumber' must be greater than 0");
        if (fromLineNumber > toLineNumber)
            throw new NotAcceptableException("'fromLineNumber' must be less than or equal to 'toLineNumber'");

        var project = pullRequest.getProject();

        var oldCommitId = pullRequest.getComparisonBase().commit();
        var newCommitId = pullRequest.getLatestUpdate().getHeadCommitId();

        var newBlobIdent = new BlobIdent(newCommitId.name(), filePath, FileMode.REGULAR_FILE.getBits());
        var lines = project.readLines(newBlobIdent, WhitespaceOption.DO_NOT_IGNORE, false);
        if (lines == null)
            throw new NotFoundException("File not found or not a text file in head commit: " + filePath);
        if (toLineNumber > lines.size())
            throw new NotAcceptableException("'toLineNumber' must not exceed number of lines in the file");

        var blobChange = findDiffChanges(project, oldCommitId, newCommitId, filePath, false,
                WhitespaceOption.DO_NOT_IGNORE).findFirst().orElseThrow(() ->
                new NotAcceptableException("Cannot add code comment outside of diff: '" + filePath + "' is not changed"));

        var range = new PlanarRange(fromLineNumber - 1, 0, toLineNumber - 1, lines.get(toLineNumber - 1).length());
        if (!blobChange.isVisible(new DiffPlanarRange(false, range)))
            throw new NotAcceptableException("Cannot add code comment outside of diff");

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
        compareContext.setOldCommitHash(oldCommitId.name());
        compareContext.setNewCommitHash(newCommitId.name());
        comment.setCompareContext(compareContext);

        comment.setContent(post.comment(comment, null, CodeComment.MAX_CONTENT_LEN));
        OneDev.getInstance(CodeCommentService.class).create(comment);
        return comment;
    }

    public static Stream<BlobChange> findDiffChanges(Project project, ObjectId oldCommitId, ObjectId newCommitId,
            String filePath, boolean leftSide, WhitespaceOption whitespaceOption) {
        var gitService = OneDev.getInstance(GitService.class);
        var excludedType = leftSide ? ChangeType.ADD : ChangeType.DELETE;
        return gitService.diff(project, oldCommitId, newCommitId).stream()
                .filter(it -> it.getChangeType() != excludedType
                        && filePath.equals(leftSide ? it.getOldPath() : it.getNewPath()))
                .map(it -> {
                    var changeType = it.getChangeType();
                    if (changeType == ChangeType.RENAME && it.getOldPath().equals(it.getNewPath()))
                        changeType = ChangeType.MODIFY;
                    var oldBlobIdent = GitUtils.getOldBlobIdent(it, oldCommitId.name());
                    var newBlobIdent = GitUtils.getNewBlobIdent(it, newCommitId.name());
                    return new BlobChange(changeType, oldBlobIdent, newBlobIdent, whitespaceOption) {

                        @Serial
                        private static final long serialVersionUID = 1L;

                        @Override
                        public Project getProject() {
                            return project;
                        }

                    };
                });
    }

    public static List<Map<String, Object>> getCodeComments(PullRequest pullRequest) {
        var project = pullRequest.getProject();
        var headCommitId = ObjectId.fromString(pullRequest.getLatestUpdate().getHeadCommitHash());
        Map<Pair<String, String>, Map<Integer, Integer>> lineMappingCache = new HashMap<>();

        var codeComments = new ArrayList<Map<String, Object>>();
        pullRequest.getCodeComments().stream()
                .sorted(Comparator.comparing(CodeComment::getId))
                .forEach(comment -> {
                    Mark mark = comment.getMark();
                    String commentCommitHash = mark.getCommitHash();
                    String path = mark.getPath();

                    PlanarRange mappedRange;
                    if (commentCommitHash.equals(headCommitId.name())) {
                        mappedRange = mark.getRange();
                    } else {
                        var key = new ImmutablePair<>(commentCommitHash, path);
                        var lineMapping = lineMappingCache.computeIfAbsent(key, k -> {
                            BlobIdent newBlobIdent = new BlobIdent(headCommitId.name(), path, FileMode.REGULAR_FILE.getBits());
                            List<String> newLines = project.readLines(newBlobIdent, WhitespaceOption.DO_NOT_IGNORE, false);
                            if (newLines != null) {
                                BlobIdent oldBlobIdent = new BlobIdent(commentCommitHash, path, FileMode.REGULAR_FILE.getBits());
                                List<String> oldLines = project.readLines(oldBlobIdent, WhitespaceOption.DO_NOT_IGNORE, false);
                                if (oldLines != null)
                                    return DiffUtils.mapLines(oldLines, newLines);
                            }
                            return new HashMap<Integer, Integer>();
                        });
                        mappedRange = DiffUtils.mapRange(lineMapping, mark.getRange());
                    }
                    var commentMap = new LinkedHashMap<String, Object>();
                    commentMap.put("id", comment.getId());
                    commentMap.put("filePath", path);
                    if (mappedRange != null) {
                        commentMap.put("startLine", mappedRange.getFromRow() + 1);
                        commentMap.put("endLine", mappedRange.getToRow() + 1);
                    } else {
                        commentMap.put("startLine", mark.getRange().getFromRow() + 1);
                        commentMap.put("endLine", mark.getRange().getToRow() + 1);
                        commentMap.put("commit", mark.getCommitHash());
                    }
                    commentMap.put("user", comment.getUser().getName());
                    commentMap.put("date", comment.getCreateDate());
                    commentMap.put("content", comment.getContent());
                    commentMap.put("resolved", comment.isResolved());

                    var replies = new ArrayList<Map<String, Object>>();
                    comment.getReplies().stream()
                            .sorted(Comparator.comparing(CodeCommentReply::getId))
                            .forEach(reply -> {
                                var replyMap = new LinkedHashMap<String, Object>();
                                replyMap.put("user", reply.getUser().getName());
                                replyMap.put("date", reply.getDate());
                                replyMap.put("content", reply.getContent());
                                replies.add(replyMap);
                            });
                    commentMap.put("replies", replies);

                    codeComments.add(commentMap);
                });
        return codeComments;
    }

}
