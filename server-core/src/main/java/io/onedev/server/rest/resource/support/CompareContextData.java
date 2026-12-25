package io.onedev.server.rest.resource.support;

import java.io.Serial;
import java.io.Serializable;

import io.onedev.server.rest.annotation.Api;
import jakarta.validation.constraints.NotBlank;

public class CompareContextData implements Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

	@Api(description="Full old commit hash. For a pull request diff, use 40 zeros to start at the selected "
			+ "update's comparison base or an earlier update head for incremental changes.")
	private String oldCommitHash;

	@Api(description="Full new commit hash. For a pull request, use an update head.")
	private String newCommitHash;

	@Api(description="Optional pull request id")
	private Long pullRequestId;

	@NotBlank
	public String getOldCommitHash() {
		return oldCommitHash;
	}

	public void setOldCommitHash(String oldCommitHash) {
		this.oldCommitHash = oldCommitHash;
	}

	@NotBlank
	public String getNewCommitHash() {
		return newCommitHash;
	}

	public void setNewCommitHash(String newCommitHash) {
		this.newCommitHash = newCommitHash;
	}

	public Long getPullRequestId() {
		return pullRequestId;
	}

	public void setPullRequestId(Long pullRequestId) {
		this.pullRequestId = pullRequestId;
	}

}
