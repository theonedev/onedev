package io.onedev.server.exception;

import java.io.Serializable;

public class RedundantPullRequestException extends NotAcceptableException {

	public sealed interface Reason extends Serializable {
		record SameBranch() implements Reason {}

		record ExistingRequest(long requestId) implements Reason {}

		record TargetUpToDate() implements Reason {}
	}

	private final Reason reason;

	public RedundantPullRequestException(Reason reason, String message) {
		super(message);
		this.reason = reason;
	}

	public Reason getReason() {
		return reason;
	}

}
