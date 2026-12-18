package io.onedev.server.search.entity.codecomment;

import static io.onedev.server.web.translation.Translation._T;

import java.io.Serial;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;

import org.jspecify.annotations.Nullable;

import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.User;
import io.onedev.server.util.ProjectScope;
import io.onedev.server.util.criteria.Criteria;

public class RepliedByMeCriteria extends Criteria<CodeComment> {

	@Serial
	private static final long serialVersionUID = 1L;

	@Override
	public Predicate getPredicate(@Nullable ProjectScope projectScope, CriteriaQuery<?> query, From<CodeComment, CodeComment> from, CriteriaBuilder builder) {
		var user = User.get();
		if (user == null)
			throw new NotAcceptableException(_T("Please login to perform this query"));
		Subquery<CodeCommentReply> replyQuery = query.subquery(CodeCommentReply.class);
		Root<CodeCommentReply> reply = replyQuery.from(CodeCommentReply.class);
		replyQuery.select(reply);
		var predicate = builder.and(
				builder.equal(reply.get(CodeCommentReply.PROP_COMMENT), from),
				builder.equal(reply.get(CodeCommentReply.PROP_USER), user));
		return builder.exists(replyQuery.where(predicate));
	}

	@Override
	public boolean matches(CodeComment comment) {
		var user = User.get();
		if (user == null)
			throw new NotAcceptableException(_T("Please login to perform this query"));
		return comment.getReplies().stream().anyMatch(it -> it.getUser().equals(user));
	}

	@Override
	public String toStringWithoutParens() {
		return CodeCommentQuery.getRuleName(CodeCommentQueryLexer.RepliedByMe);
	}

}
