package io.onedev.server.ai;

import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.onedev.server.model.User;
import io.onedev.server.model.support.EntityComment;

class CommentHelper {

    static Map<String, Object> getDetail(EntityComment comment, @Nullable User ai) {
        var data = new LinkedHashMap<String, Object>();
        data.put("id", comment.getId());
        putAuthorInfo(data, comment.getUser(), ai);
        data.put("date", comment.getDate());
        data.put("content", comment.getContent());
        return data;
    }

    static void putAuthorInfo(Map<String, Object> data, User author, @Nullable User ai) {
        data.put("user", author.getName());
        if (ai != null)
            data.put("authorEntitledToAi", author.getId() > 0 && author.isEntitledToAi(ai));
    }
}
