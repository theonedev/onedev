package io.onedev.server.exception;

public class UnrelatedPullRequestHistoryException extends NotAcceptableException {

	public UnrelatedPullRequestHistoryException() {
		super("History of target branch and source branch are unrelated");
	}

}
