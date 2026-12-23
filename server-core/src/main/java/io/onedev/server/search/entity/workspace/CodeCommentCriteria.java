package io.onedev.server.search.entity.workspace;

import java.io.Serial;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Predicate;

import org.jspecify.annotations.Nullable;

import io.onedev.server.model.CodeComment;
import io.onedev.server.model.Workspace;
import io.onedev.server.util.ProjectScope;
import io.onedev.server.util.criteria.Criteria;

public class CodeCommentCriteria extends Criteria<Workspace> {

	@Serial
	private static final long serialVersionUID = 1L;

	private final Long commentId;

	private final int operator;

	public CodeCommentCriteria(Long commentId, int operator) {
		this.commentId = commentId;
		this.operator = operator;
	}

	@Override
	public Predicate getPredicate(@Nullable ProjectScope projectScope, CriteriaQuery<?> query,
			From<Workspace, Workspace> from, CriteriaBuilder builder) {
		var id = from.get(Workspace.PROP_CODE_COMMENT).get(CodeComment.PROP_ID);
		if (operator == WorkspaceQueryLexer.IsNot)
			return builder.or(builder.isNull(id), builder.notEqual(id, commentId));
		return builder.equal(id, commentId);
	}

	@Override
	public boolean matches(Workspace workspace) {
		var matches = commentId.equals(CodeComment.idOf(workspace.getCodeComment()));
		return operator == WorkspaceQueryLexer.IsNot ? !matches : matches;
	}

	@Override
	public String toStringWithoutParens() {
		return quote(Workspace.NAME_CODE_COMMENT) + " " + WorkspaceQuery.getRuleName(operator) + " " + quote("#" + commentId);
	}

}
