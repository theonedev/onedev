package io.onedev.server.exception;

public class PullRequestStackChangedException extends NotAcceptableException {

	public PullRequestStackChangedException() {
		super("The stack changed while merging. Please retry.");
	}

}
