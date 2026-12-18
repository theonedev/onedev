package io.onedev.server.search.entity.codecomment;

import java.io.Serial;

import org.jspecify.annotations.Nullable;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Predicate;

import io.onedev.commons.utils.match.WildcardUtils;
import io.onedev.server.model.CodeComment;
import io.onedev.server.util.ProjectScope;
import io.onedev.server.util.criteria.Criteria;

public class ContentCriteria extends Criteria<CodeComment> {

	@Serial
	private static final long serialVersionUID = 1L;

	private final String value;
	
	public ContentCriteria(String value) {
		this.value = value;
	}

	@Override
	public Predicate getPredicate(@Nullable ProjectScope projectScope, CriteriaQuery<?> query, From<CodeComment, CodeComment> from, CriteriaBuilder builder) {
		Expression<String> attribute = from.get(CodeComment.PROP_CONTENT);
		return builder.and(builder.isFalse(from.get(CodeComment.PROP_DRAFT)),
				builder.like(builder.lower(attribute), "%" + value.toLowerCase().replace('*', '%') + "%"));
	}

	@Override
	public boolean matches(CodeComment comment) {
		return !comment.isDraft() && WildcardUtils.matchString("*" + value.toLowerCase() + "*", comment.getContent());
	}

	@Override
	public String toStringWithoutParens() {
		return quote(CodeComment.NAME_CONTENT) + " " 
				+ CodeCommentQuery.getRuleName(CodeCommentQueryLexer.Contains) + " " 
				+ quote(value);
	}

}
