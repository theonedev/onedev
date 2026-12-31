package io.onedev.server.service;

import java.util.Collection;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestChange;
import io.onedev.server.model.PullRequestReview;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.User;

public interface PullRequestReviewService extends EntityService<PullRequestReview> {

	/** Apply branch and file review requirements and record any shortage as a merge blocker. Draft changes stay in memory. */
	void reconcile(User actor, PullRequest request, Collection<User> proposedExclusions);

	/** Check the proposed reviewer's eligibility and add them, preserving any active decision. The caller authorizes the actor. */
	void addReviewer(User actor, PullRequest request, User reviewer);

	/** Request another decision from an active reviewer. Repeating a pending request has no effect. */
	void requestReview(User actor, PullRequest request, User reviewer);

	/** Apply a review decision. The caller authorizes the reviewer and persists the returned change. */
	PullRequestChange applyDecision(User reviewer, PullRequestUpdate update, boolean approved);

	/** The caller authorizes project access. Prepare the note only after validating the reviewer and update. */
	void submitDecision(User reviewer, PullRequestUpdate update, boolean approved, Supplier<@Nullable String> note);

}
