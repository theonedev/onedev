package io.onedev.server.model.support;

import io.onedev.server.util.diff.WhitespaceOption;
import org.apache.commons.lang3.builder.EqualsBuilder;
import org.apache.commons.lang3.builder.HashCodeBuilder;

import org.eclipse.jgit.lib.ObjectId;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serial;
import java.io.Serializable;

@Embeddable
public class CompareContext implements Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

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
				.append(oldCommitHash, otherContext.oldCommitHash)
				.append(newCommitHash, otherContext.newCommitHash)
				.append(whitespaceOption, otherContext.whitespaceOption)
				.isEquals();
	}

	@Override
	public int hashCode() {
		return new HashCodeBuilder(17, 37)
				.append(oldCommitHash)
				.append(newCommitHash)
				.append(whitespaceOption)
				.toHashCode();
	}
	
}
