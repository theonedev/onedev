package io.onedev.server.ai;

import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.ws.rs.NotAcceptableException;

import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.subject.Subject;
import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.server.OneDev;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.User;
import io.onedev.server.model.support.Mark;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.CodeCommentDraft;

public class CodeCommentHelper {
    
    static Map<String, Object> addReply(Subject subject, CodeComment comment, boolean draft, TodPost post) {
        var user = SecurityUtils.getUser(subject);
        if (user == null)
            throw new UnauthenticatedException();

        if (!SecurityUtils.canReadCode(subject, comment.getProject()) || !comment.isVisibleTo(user))
            throw new UnauthorizedException();
        SecurityUtils.checkWorkOnProject(subject, comment.getProject());
        if (draft && comment.getRequest() == null)
            throw new NotAcceptableException("Draft replies require a pull request");

        var reply = new CodeCommentReply();
        reply.setComment(comment);
        reply.setDraft(draft);
        reply.setContent(post.comment(comment, null, CodeCommentReply.MAX_CONTENT_LEN));
        reply.setUser(user);
        reply.setDate(new Date());
        getCodeCommentReplyService().create(reply);

        return Map.of("id", reply.getId(), "link", getUrlService().urlFor(reply, true));
    }

    public static Map<String, Object> getIdentity(CodeComment comment) {
        return Map.of("id", comment.getId(), "link", getUrlService().urlFor(comment, true));
    }

    static Map<String, Object> getDraftDetail(CodeCommentDraft draft) {
        var data = new LinkedHashMap<String, Object>();
        data.put("commentId", draft.commentId());
        if (draft.replyId() != null)
            data.put("replyId", draft.replyId());
        putLocation(data, draft.comment().getMark());
        data.put("content", draft.content());
        return data;
    }

    public static Map<String, Object> getDetail(CodeComment comment, @Nullable User ai) {
        var typeReference = new TypeReference<LinkedHashMap<String, Object>>() {};
        var data = getObjectMapper().convertValue(comment, typeReference);
        data.remove("uuid");
        data.remove("userId");
        CommentHelper.putAuthorInfo(data, comment.getUser(), ai);
        data.remove("statusChangedById");
        if (comment.getStatusChangedBy() != null)
            data.put("statusChangedBy", comment.getStatusChangedBy().getName());
        data.put("project", comment.getProject().getPath());
        putLocation(data, comment.getMark());
        data.remove("lastActivity");
        data.remove("compareContext");
        data.remove("mark");
        return data;
    }

    static void putLocation(Map<String, Object> data, Mark mark) {
        data.put("commitHash", mark.getCommitHash());
        data.put("filePath", mark.getPath());
        data.put("fromLineNumber", mark.getRange().getFromRow() + 1);
        data.put("toLineNumber", mark.getRange().getToRow() + 1);
    }

    public static List<Map<String, Object>> getReplies(CodeComment comment, @Nullable User ai) {
        return comment.getVisibleReplies(null).stream().map(reply -> CommentHelper.getDetail(reply, ai)).toList();
    }

    private static ObjectMapper getObjectMapper() {
        return OneDev.getInstance(ObjectMapper.class);
    }

    private static CodeCommentReplyService getCodeCommentReplyService() {
        return OneDev.getInstance(CodeCommentReplyService.class);
    }

    private static UrlService getUrlService() {
        return OneDev.getInstance(UrlService.class);
    }
    
}
