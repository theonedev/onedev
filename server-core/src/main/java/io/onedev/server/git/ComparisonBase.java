package io.onedev.server.git;

import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import java.io.Serializable;
import java.util.List;

public record ComparisonBase(ObjectId commit, boolean clean, boolean synthetic) implements Serializable {

	public ComparisonBase(ObjectId commit, boolean clean) {
		this(commit, clean, false);
	}

	/** Cached synthetic bases for this repository, keyed by sorted candidates and the preferred base. */
	public interface Cache {
		@Nullable ComparisonBase get(List<ObjectId> bases, ObjectId preferred);

		void put(List<ObjectId> bases, ObjectId preferred, ComparisonBase base);
	}
}
