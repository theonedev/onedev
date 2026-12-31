package io.onedev.server.model.support.pullrequest;

import io.onedev.server.model.PullRequest;
import org.jspecify.annotations.Nullable;

import java.io.Serializable;
import java.util.List;
import java.util.stream.Collectors;

public record PullRequestStack(@Nullable String trunk, List<StackError> errors, List<Node> path, List<Node> members) {

	public static final PullRequestStack ORDINARY = new PullRequestStack(null, List.of(), List.of(), List.of());

	public boolean hasErrors() {
		return !errors.isEmpty();
	}

	public @Nullable String error() {
		return hasErrors() ? errors.stream().map(StackError::describe).collect(Collectors.joining(". ")) : null;
	}

	public boolean isStacked() {
		return !hasErrors() && members.size() > 1;
	}

	public record StackError(String message, List<Node> nodes) implements Serializable {
		public List<String> requestDescriptions() {
			return nodes.stream().map(Node::describe).toList();
		}

		private String describe() {
			return message + ": " + String.join(", ", requestDescriptions());
		}
	}

	public record Node(@Nullable Long id, @Nullable Long number, String source, String target, @Nullable String title)
			implements Serializable {

		public static Node of(PullRequest request) {
			return new Node(request.getId(), request.isNew() ? null : request.getNumber(),
					request.getSourceBranch(), request.getTargetBranch(), request.getTitle());
		}

		private String describe() {
			var branches = target + " ← " + source;
			return number != null ? "#" + number + " (" + branches + ")" : branches;
		}
	}
}
