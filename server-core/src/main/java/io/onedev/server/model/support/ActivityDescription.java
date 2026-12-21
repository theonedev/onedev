package io.onedev.server.model.support;

import org.jspecify.annotations.Nullable;

/** English wording for a sentence with a linked or plain-text actor, or no actor. */
public record ActivityDescription(@Nullable String action, String withoutActor) {

	/** A past-tense verb phrase, for example "changed the title". */
	public static ActivityDescription action(String action) {
		return action(action, "Someone " + action);
	}

	public static ActivityDescription action(String action, String withoutActor) {
		return new ActivityDescription(action, withoutActor);
	}

	/** A complete sentence about an event with no actor. */
	public static ActivityDescription statement(String sentence) {
		return new ActivityDescription(null, sentence);
	}

	public String format(@Nullable String actor) {
		return actor != null && action != null ? actor + " " + action : withoutActor;
	}

}
