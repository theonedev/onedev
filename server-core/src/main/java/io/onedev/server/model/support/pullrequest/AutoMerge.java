package io.onedev.server.model.support.pullrequest;

import static java.util.Objects.requireNonNull;

import java.io.Serial;
import java.io.Serializable;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.ManyToOne;
import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.onedev.server.model.User;

@Embeddable
public class AutoMerge implements Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

	public static final String COLUMN_ENABLED = "AUTO_MERGE_ENABLED";

	public static final String COLUMN_USER = "AUTO_MERGE_USER";
	 	
	public static final String COLUMN_COMMIT_MESSAGE = "AUTO_MERGE_COMMIT_MESSAGE";

	@Column(name=COLUMN_ENABLED, nullable = false)
	private boolean enabled;

	@ManyToOne(fetch=FetchType.LAZY)
	@JoinColumn(name=COLUMN_USER)
	private User user;

	@JsonIgnore
	@Lob
	@Column(name="AUTO_MERGE_PLAN")
	private PullRequestMergePlan mergePlan;
	
	@Column(length=1048576, name=COLUMN_COMMIT_MESSAGE)
	private String commitMessage;

	public boolean isEnabled() {
		return enabled;
	}

	public void enable(User user, PullRequestMergePlan plan) {
		requireNonNull(user);
		requireNonNull(plan);
		this.user = user;
		mergePlan = plan;
		enabled = true;
	}

	public void disable() {
		enabled = false;
		user = null;
		mergePlan = null;
	}

	public @Nullable User getUser() {
		return user;
	}

	public @Nullable PullRequestMergePlan getMergePlan() {
		return mergePlan;
	}

	@Nullable
	public String getCommitMessage() {
		return commitMessage;
	}

	public void setCommitMessage(@Nullable String commitMessage) {
		this.commitMessage = commitMessage;
	}
	
}
