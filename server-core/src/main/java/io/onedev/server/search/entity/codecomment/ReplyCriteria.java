package io.onedev.server.search.entity.codecomment;

import static io.onedev.commons.utils.match.WildcardUtils.matchString;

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
import io.onedev.server.util.ProjectScope;
import io.onedev.server.util.criteria.Criteria;

public class ReplyCriteria extends Criteria<CodeComment> {

	@Serial
	private static final long serialVersionUID = 1L;

	private final String value;
	
	public ReplyCriteria(String value) {
		this.value = value;
	}

	@Override
	public Predicate getPredicate(@Nullable ProjectScope projectScope, CriteriaQuery<?> query, From<CodeComment, CodeComment> from, CriteriaBuilder builder) {
		Subquery<CodeCommentReply> replyQuery = query.subquery(CodeCommentReply.class);
		Root<CodeCommentReply> replyRoot = replyQuery.from(CodeCommentReply.class);
		replyQuery.select(replyRoot);

		replyQuery.where(
				builder.equal(replyRoot.get(CodeCommentReply.PROP_COMMENT), from),
				builder.isFalse(replyRoot.get(CodeCommentReply.PROP_DRAFT)),
				builder.like(builder.lower(replyRoot.get(CodeCommentReply.PROP_CONTENT)),
						"%" + value.toLowerCase().replace('*', '%') + "%"));
		return builder.and(builder.isFalse(from.get(CodeComment.PROP_DRAFT)), builder.exists(replyQuery));
	}

	@Override
	public boolean matches(CodeComment comment) {
		if (comment.isDraft())
			return false;
		for (CodeCommentReply reply: comment.getReplies()) {
			if (!reply.isDraft() && matchString("*" + value.toLowerCase() + "*", reply.getContent().toLowerCase()))
				return true;
		}
		return false;
	}

	@Override
	public String toStringWithoutParens() {
		return quote(CodeComment.NAME_REPLY) + " " 
				+ CodeCommentQuery.getRuleName(CodeCommentQueryLexer.Contains) + " " 
				+ quote(value);
	}

}
