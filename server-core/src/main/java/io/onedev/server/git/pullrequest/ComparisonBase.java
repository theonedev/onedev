package io.onedev.server.git.pullrequest;

import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import java.io.Serializable;
import java.util.List;

public record ComparisonBase(ObjectId commit, boolean clean, boolean synthetic) implements Serializable {

	public ComparisonBase(ObjectId commit, boolean clean) {
		this(commit, clean, false);
	}

	/** Repository-local cache of synthetic bases. Each comparison type has its own key space. */
	public interface Cache {
		@Nullable ComparisonBase get(List<ObjectId> bases, ObjectId head);

		void put(List<ObjectId> bases, ObjectId head, ComparisonBase base);
	}
}
