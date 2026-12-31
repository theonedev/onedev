package io.onedev.server.git.pullrequest;

import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import java.io.Serializable;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;

import static io.onedev.server.web.translation.Translation._T;
import static java.nio.charset.StandardCharsets.UTF_8;

public record PullRequestMergeResult(@Nullable ObjectId commit, @Nullable Failure failure) implements Serializable {

	public enum Cause {
		UNRELATED, BASE_CONFLICT, MERGE_CONFLICT, REPLAY_CONFLICT, ORIGINAL_MERGE_CONFLICT,
		UNSUPPORTED_MERGE, VERIFICATION_CONFLICT, VERIFICATION_MISMATCH
	}

	public record Failure(Cause cause, @Nullable ObjectId originalMerge, int fileCount,
						  List<String> paths) implements Serializable {
		public String describe() {
			var message = describeCause();
			if (fileCount != 0)
				message += " " + MessageFormat.format(_T("Affected files ({0}): {1}"), fileCount, String.join(", ", paths));
			return message;
		}

		public String describeCause() {
			return switch (cause) {
				case UNRELATED -> _T("The source and target histories have no common ancestor.");
				case BASE_CONFLICT -> _T("The comparison base has conflicts.");
				case MERGE_CONFLICT -> _T("There are merge conflicts.");
				case REPLAY_CONFLICT -> _T("A commit could not be replayed. Rebase the source branch manually.");
				case ORIGINAL_MERGE_CONFLICT -> MessageFormat.format(
						_T("Reconstructing merge {0} caused conflicts. Rebase the source branch manually."), originalMerge.name());
				case UNSUPPORTED_MERGE -> MessageFormat.format(
						_T("Merge {0} has more than two parents. Rebase the source branch manually."), originalMerge.name());
				case VERIFICATION_CONFLICT -> _T("The expected rebase tree could not be merged cleanly. Rebase the source branch manually.");
				case VERIFICATION_MISMATCH -> _T("The rebased tree differs from the expected tree. Rebase the source branch manually.");
			};
		}
	}

	public static PullRequestMergeResult failed(Cause cause, @Nullable ObjectId originalMerge, Collection<String> paths) {
		var sorted = new TreeSet<>(paths);
		var sample = new ArrayList<String>();
		int bytes = 0;
		for (var path : sorted) {
			int length = path.getBytes(UTF_8).length;
			if (bytes + length > 4096)
				continue;
			sample.add(path);
			bytes += length;
			if (sample.size() == 20)
				break;
		}
		return new PullRequestMergeResult(null, new Failure(cause, originalMerge, sorted.size(), List.copyOf(sample)));
	}
}
