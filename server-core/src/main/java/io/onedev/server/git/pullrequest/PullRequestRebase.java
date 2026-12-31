package io.onedev.server.git.pullrequest;

import com.fasterxml.jackson.annotation.JsonCreator;
import org.jspecify.annotations.Nullable;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

/** On failure, return either an editable conflict or the reason resolution cannot proceed. */
public record PullRequestRebase(PullRequestMergeResult result, @Nullable Conflict conflict,
								@Nullable Unsupported unsupported) implements Serializable {

	/** The path sample can be shorter than the full file count. */
	public record Unsupported(String reason, String message, int fileCount, List<String> paths,
							  @Nullable String originalMerge) implements Serializable {
		public static Unsupported from(PullRequestMergeResult.Failure failure) {
			return new Unsupported(failure.cause().name(), failure.describeCause(), failure.fileCount(),
					failure.paths(), failure.originalMerge() != null ? failure.originalMerge().name() : null);
		}
	}

	public record GitFile(int mode, byte[] content) implements Serializable {
		@JsonCreator
		public GitFile {}
	}

	/** A missing stage means that the file did not exist on that side. */
	public record FileStages(@Nullable GitFile base, @Nullable GitFile ours, @Nullable GitFile theirs)
			implements Serializable {}

	/** Apply changes to the target checkout, then install the conflict stages. Null changes are deletions. */
	public record Conflict(String token, String commit, Map<String, FileStages> files,
						   Map<String, @Nullable GitFile> changes) implements Serializable {}

	/** Supply every conflicting path exactly once. A null value explicitly deletes that path. */
	public record Resolution(String token, Map<String, @Nullable GitFile> files) implements Serializable {
		@JsonCreator
		public Resolution {}
	}

	/** Start with an empty list. On continuation, resend all resolutions in order. */
	public record Input(List<Resolution> resolutions) implements Serializable {
		@JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
		public Input {
			if (resolutions == null)
				resolutions = List.of();
		}
	}
}
