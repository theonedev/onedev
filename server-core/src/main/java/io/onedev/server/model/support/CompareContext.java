package io.onedev.server.model.support;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.onedev.server.git.ComparisonBase;
import io.onedev.server.model.PullRequest;
import io.onedev.server.util.diff.WhitespaceOption;
import org.apache.commons.lang3.builder.EqualsBuilder;
import org.apache.commons.lang3.builder.HashCodeBuilder;

import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;
import jakarta.persistence.*;
import java.io.Serial;
import java.io.Serializable;

@Embeddable
public class CompareContext implements Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

	public static final String PROP_PULL_REQUEST = "pullRequest";
	
	@ManyToOne(fetch=FetchType.LAZY)
	@JoinColumn
	private PullRequest pullRequest;
	
	@Nullable
	public PullRequest getPullRequest() {
		return pullRequest;
	}

	public void setPullRequest(PullRequest pullRequest) {
		this.pullRequest = pullRequest;
	}

	@Column(nullable=false)
	private String oldCommitHash;
	
	@Column(nullable=false)
	private String newCommitHash;

	@Column(nullable=false)
	private WhitespaceOption whitespaceOption = WhitespaceOption.IGNORE_TRAILING;

	public String getOldCommitHash() {
		return oldCommitHash;
	}

	public void setOldCommitHash(String oldCommitHash) {
		this.oldCommitHash = oldCommitHash;
	}

	public String getNewCommitHash() {
		return newCommitHash;
	}

	public void setNewCommitHash(String newCommitHash) {
		this.newCommitHash = newCommitHash;
	}

	public ObjectId getOldCommitId() {
		return ObjectId.fromString(oldCommitHash);
	}

	/** PR diffs store zero for the PR base or the previous update head for an incremental diff. */
	public ComparisonBase getEffectiveComparisonBase() {
		if (pullRequest != null && !oldCommitHash.equals(newCommitHash))
			return pullRequest.getUpdateComparison(oldCommitHash, newCommitHash).base();
		return new ComparisonBase(getOldCommitId(), true);
	}

	public ObjectId getNewCommitId() {
		return ObjectId.fromString(newCommitHash);
	}

	public WhitespaceOption getWhitespaceOption() {
		return whitespaceOption;
	}

	public void setWhitespaceOption(WhitespaceOption whitespaceOption) {
		this.whitespaceOption = whitespaceOption;
	}
	
	@Override
	public boolean equals(Object other) {
		if (!(other instanceof CompareContext))
			return false;
		if (this == other)
			return true;
		CompareContext otherContext = (CompareContext) other;
		return new EqualsBuilder()
				.append(pullRequest, otherContext.pullRequest)
				.append(oldCommitHash, otherContext.oldCommitHash)
				.append(newCommitHash, otherContext.newCommitHash)
				.append(whitespaceOption, otherContext.whitespaceOption)
				.isEquals();
	}

	@Override
	public int hashCode() {
		return new HashCodeBuilder(17, 37)
				.append(pullRequest)
				.append(oldCommitHash)
				.append(newCommitHash)
				.append(whitespaceOption)
				.toHashCode();
	}
	
}
