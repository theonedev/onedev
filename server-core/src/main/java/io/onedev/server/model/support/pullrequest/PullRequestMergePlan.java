package io.onedev.server.model.support.pullrequest;

import io.onedev.server.model.PullRequest;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public final class PullRequestMergePlan implements Serializable {

	@Serial
	private static final long serialVersionUID = 0L;

	private List<Layer> layers;

	public PullRequestMergePlan(List<Layer> layers) {
		this.layers = new ArrayList<>(layers);
	}

	public String targetBranch() {
		return layers.get(0).targetBranch();
	}

	public List<Layer> layers() {
		return Collections.unmodifiableList(layers);
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof PullRequestMergePlan plan && layers.equals(plan.layers);
	}

	@Override
	public int hashCode() {
		return layers.hashCode();
	}

	public static PullRequestMergePlan ordinary(PullRequest request) {
		return new PullRequestMergePlan(List.of(Layer.of(request)));
	}

	public static final class Layer implements Serializable {

		@Serial
		private static final long serialVersionUID = 0L;

		private Long requestId;
		private String targetBranch;
		private String headCommitHash;
		private MergeStrategy strategy;

		public Layer(Long requestId, String targetBranch, String headCommitHash, MergeStrategy strategy) {
			this.requestId = requestId;
			this.targetBranch = targetBranch;
			this.headCommitHash = headCommitHash;
			this.strategy = strategy;
		}

		public Long requestId() {
			return requestId;
		}

		public String targetBranch() {
			return targetBranch;
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof Layer layer && Objects.equals(requestId, layer.requestId)
					&& Objects.equals(targetBranch, layer.targetBranch) && Objects.equals(headCommitHash, layer.headCommitHash)
					&& strategy == layer.strategy;
		}

		@Override
		public int hashCode() {
			return Objects.hash(requestId, targetBranch, headCommitHash, strategy);
		}

		public static Layer of(PullRequest request) {
			return new Layer(request.getId(), request.getTargetBranch(),
					request.getLatestUpdate().getHeadCommitHash(), request.getMergeStrategy());
		}
	}
}
