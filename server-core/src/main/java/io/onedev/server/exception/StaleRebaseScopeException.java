package io.onedev.server.exception;

public class StaleRebaseScopeException extends NotAcceptableException {

	public StaleRebaseScopeException() {
		super("The pull request is no longer in the selected rebase scope.");
	}

}
