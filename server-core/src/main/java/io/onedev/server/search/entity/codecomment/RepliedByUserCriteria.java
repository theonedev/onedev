package io.onedev.server.search.entity.codecomment;

import java.io.Serial;

import org.jspecify.annotations.Nullable;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;

import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.User;
import io.onedev.server.util.ProjectScope;
import io.onedev.server.util.criteria.Criteria;

public class RepliedByUserCriteria extends Criteria<CodeComment> {

	@Serial
	private static final long serialVersionUID = 1L;

	private final User user;
	
	public RepliedByUserCriteria(User user) {
		this.user = user;
	}
	
	@Override
	public Predicate getPredicate(@Nullable ProjectScope projectScope, CriteriaQuery<?> query, From<CodeComment, CodeComment> from, CriteriaBuilder builder) {
		Subquery<CodeCommentReply> replyQuery = query.subquery(CodeCommentReply.class);
		Root<CodeCommentReply> reply = replyQuery.from(CodeCommentReply.class);
		replyQuery.select(reply);
		var predicate = builder.and(
				builder.equal(reply.get(CodeCommentReply.PROP_COMMENT), from),
				builder.equal(reply.get(CodeCommentReply.PROP_USER), user));
		if (!user.equals(User.get()))
			predicate = builder.and(predicate, builder.isFalse(reply.get(CodeCommentReply.PROP_DRAFT)));
		return builder.exists(replyQuery.where(predicate));
	}

	@Override
	public boolean matches(CodeComment comment) {
		var viewer = User.get();
		return comment.getReplies().stream().anyMatch(it -> it.getUser().equals(user) && it.isVisibleTo(viewer));
	}

	@Override
	public String toStringWithoutParens() {
		return CodeCommentQuery.getRuleName(CodeCommentQueryLexer.RepliedBy) + " " + quote(user.getName());
	}

}
