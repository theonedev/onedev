package io.onedev.server.search.buildmetric;

import java.io.Serial;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

import io.onedev.server.buildspec.param.spec.ParamSpec;
import io.onedev.server.model.Build;
import io.onedev.server.model.BuildParam;

public class ParamCriteria extends BuildMetricCriteria {

	@Serial
	private static final long serialVersionUID = 1L;

	private final String name;
	
	private final String value;
	
	private final int operator;
	
	public ParamCriteria(String name, String value, int operator) {
		this.name = name;
		this.value = value;
		this.operator = operator;
	}

	@Override
	public Predicate getPredicate(Root<?> metricRoot, Join<?, ?> buildJoin, CriteriaBuilder builder) {
		Join<?, ?> paramJoin = buildJoin.join(Build.PROP_PARAMS, JoinType.LEFT);
		paramJoin.on(
				builder.equal(paramJoin.get(BuildParam.PROP_NAME), name),
				builder.notEqual(paramJoin.get(BuildParam.PROP_TYPE), ParamSpec.SECRET),
				builder.equal(paramJoin.get(BuildParam.PROP_VALUE), value));
		var predicate = paramJoin.isNotNull();
		if (operator == BuildMetricQueryLexer.IsNot)
			predicate = builder.not(predicate);
		return predicate;
	}

	@Override
	public String toStringWithoutParens() {
		return quote(name) + " " 
				+ BuildMetricQuery.getRuleName(operator) + " " 
				+ quote(value);
	}
	
}
