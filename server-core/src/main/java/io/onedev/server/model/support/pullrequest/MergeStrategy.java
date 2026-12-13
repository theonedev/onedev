package io.onedev.server.model.support.pullrequest;

import io.onedev.commons.utils.WordUtils;

public enum MergeStrategy {

	CREATE_MERGE_COMMIT("Add all commits from source branch to target branch with a merge commit"),
	CREATE_MERGE_COMMIT_IF_NECESSARY("Only create merge commit if target branch cannot be fast-forwarded to source branch"),
	SQUASH_SOURCE_BRANCH_COMMITS("Squash all commits from source branch into a single commit in target branch"),
	REBASE_SOURCE_BRANCH_COMMITS("Rebase all commits from source branch onto target branch");

	private final String description;

	MergeStrategy(String description) {
		this.description = description;
	}

	public String getDescription() {
		return description;
	}

	@Override
	public String toString() {
		return WordUtils.toWords(name());
	}

	public static MergeStrategy fromString(String displayName) {
		return MergeStrategy.valueOf(WordUtils.toUnderscored(displayName));
	}
}
