package io.onedev.server.model.support;

public interface Activity {

	/** Short, standalone text for email subjects and channel titles. */
	String getActivityTitle();

	/**
	 * Describes what happened in timelines and notifications, without a timestamp or trailing punctuation.
	 * Omit values already shown in the activity detail.
	 */
	ActivityDescription getActivityDescription();

	/**
	 * Compact wording for places where space is limited, such as {@link LastActivity} in lists.
	 * Override when the full description includes paths, names or other lengthy details.
	 */
	default ActivityDescription getShortActivityDescription() {
		return getActivityDescription();
	}

}
