package io.onedev.server.model.support.pullrequest;

import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.pullrequest.PullRequestStack.Node;
import io.onedev.server.model.support.pullrequest.PullRequestStack.StackError;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/** A project graph of open same-project pull requests. Holds no Hibernate entities. */
public final class PullRequestStackGraph {

	private final Long projectId;
	private final List<Node> nodes;
	private final Set<String> trunks;
	private final Map<Long, Node> byId = new HashMap<>();
	private final Map<Node, Membership> memberships = new HashMap<>();
	private final Map<Node, Set<StackError>> errors = new HashMap<>();
	private final Map<Node, PullRequestStack> stacks = new ConcurrentHashMap<>();

	public PullRequestStackGraph(Long projectId, Collection<Node> nodes, Collection<String> trunks) {
		this.projectId = projectId;
		this.nodes = nodes.stream().sorted(Comparator.comparing(Node::number,
				Comparator.nullsLast(Comparator.naturalOrder()))).toList();
		this.trunks = Set.copyOf(trunks);
		Map<String, List<Node>> bySource = new HashMap<>();
		Map<String, List<Node>> byTarget = new HashMap<>();
		for (var node : this.nodes) {
			byId.put(node.id(), node);
			bySource.computeIfAbsent(node.source(), ignored -> new ArrayList<>()).add(node);
			byTarget.computeIfAbsent(node.target(), ignored -> new ArrayList<>()).add(node);
		}

		for (var root : this.nodes) {
			if (!this.trunks.contains(root.target()))
				continue;
			var parents = new LinkedHashMap<Node, Node>();
			var stackErrors = new LinkedHashSet<StackError>();
			collect(root, byTarget, parents, stackErrors);
			if (parents.size() > 1) {
				var conflictingBranches = new HashSet<String>();
				for (var member : parents.keySet()) {
					var alternatives = bySource.get(member.source());
					if (alternatives.size() > 1 && conflictingBranches.add(member.source())) {
						var conflictingRequests = alternatives.stream().map(PullRequestStackGraph::describe).toList();
						var error = new StackError("Multiple open pull requests use source branch " + member.source(),
								conflictingRequests);
						stackErrors.add(error);
						for (var alternative : alternatives) {
							if (!this.trunks.contains(alternative.target()) || byTarget.containsKey(alternative.source()))
								addErrors(alternative, Set.of(error));
						}
					}
				}
			}
			var membership = new Membership(root.target(), parents, List.copyOf(parents.keySet()));
			for (var member : membership.members()) {
				memberships.putIfAbsent(member, membership);
				addErrors(member, stackErrors);
			}
		}
	}

	private static String describe(Node node) {
		if (node.number() != null)
			return "#" + node.number() + " (" + node.target() + " ← " + node.source() + ")";
		return node.target() + " ← " + node.source();
	}

	private void collect(Node root, Map<String, List<Node>> byTarget, Map<Node, Node> parents, Set<StackError> stackErrors) {
		var path = new ArrayDeque<Frame>();
		var activeBranches = new HashSet<String>();
		activeBranches.add(root.target());
		visit(root, null, byTarget, parents, stackErrors, path, activeBranches);
		while (!path.isEmpty()) {
			var frame = path.peek();
			if (frame.children().hasNext()) {
				visit(frame.children().next(), frame.node(), byTarget, parents, stackErrors, path, activeBranches);
			} else {
				activeBranches.remove(path.pop().node().source());
			}
		}
	}

	private void visit(Node node, @Nullable Node parent, Map<String, List<Node>> byTarget, Map<Node, Node> parents,
					   Set<StackError> stackErrors, ArrayDeque<Frame> path, Set<String> activeBranches) {
		if (activeBranches.contains(node.source())) {
			var cycle = new ArrayList<String>();
			cycle.add(describe(node));
			for (var frame : path) {
				cycle.add(describe(frame.node()));
				if (frame.node().target().equals(node.source()))
					break;
			}
			stackErrors.add(new StackError("Pull request stack contains a cycle", List.copyOf(cycle)));
			if (!parents.containsKey(node))
				parents.put(node, parent);
			return;
		}
		if (parents.containsKey(node))
			return;
		parents.put(node, parent);
		if (!trunks.contains(node.source())) {
			activeBranches.add(node.source());
			path.push(new Frame(node, byTarget.getOrDefault(node.source(), List.of()).iterator()));
		}
	}

	private void addErrors(Node node, Collection<StackError> stackErrors) {
		if (!stackErrors.isEmpty())
			errors.computeIfAbsent(node, ignored -> new LinkedHashSet<>()).addAll(stackErrors);
	}

	public Long projectId() {
		return projectId;
	}

	public List<Node> nodes() {
		return nodes;
	}

	public Set<String> trunks() {
		return trunks;
	}

	public PullRequestStackGraph withNodes(Collection<Node> nodes) {
		return new PullRequestStackGraph(projectId, nodes, trunks);
	}

	public PullRequestStackGraph withTrunks(Collection<String> trunks) {
		return new PullRequestStackGraph(projectId, nodes, trunks);
	}

	public PullRequestStack getStack(PullRequest request) {
		if (trunks.isEmpty() || !request.isOpen() || !request.getTargetProject().equals(request.getSourceProject()))
			return PullRequestStack.ORDINARY;
		var node = byId.get(request.getId());
		if (node != null && node.source().equals(request.getSourceBranch()) && node.target().equals(request.getTargetBranch()))
			return getStack(node);
		return stacks.computeIfAbsent(Node.of(request), current -> {
			var currentNodes = new ArrayList<>(nodes);
			currentNodes.remove(node);
			currentNodes.add(current);
			return withNodes(currentNodes).buildStack(current);
		});
	}

	public String getEffectiveTargetBranch(PullRequest request) {
		var node = byId.get(request.getId());
		if (node != null && node.target().equals(request.getTargetBranch()) && node.source().equals(request.getSourceBranch())) {
			var membership = memberships.get(node);
			return membership != null && !errors.containsKey(node) ? membership.trunk() : node.target();
		}
		var stack = getStack(request);
		return !stack.hasErrors() && stack.trunk() != null ? stack.trunk() : request.getTargetBranch();
	}

	public PullRequestStack getStack(Long requestId) {
		var node = byId.get(requestId);
		return node != null ? getStack(node) : PullRequestStack.ORDINARY;
	}

	/** The PR whose reconciliation pass covers this PR, or the PR itself for an ordinary request. */
	public Long getReconciliationRoot(Long requestId) {
		var node = byId.get(requestId);
		var membership = memberships.get(node);
		if (membership != null && !errors.containsKey(node) && membership.members().size() > 1)
			return membership.members().get(0).id();
		return requestId;
	}

	public List<Node> getMembers(Long requestId) {
		var node = byId.get(requestId);
		if (node == null)
			return List.of();
		var membership = memberships.get(node);
		return membership != null && !errors.containsKey(node) ? membership.members() : List.of(node);
	}

	public Set<Long> getDescendants(Set<Long> requestIds) {
		var descendants = new HashSet<Long>();
		var roots = requestIds.stream().map(this::getReconciliationRoot).collect(Collectors.toSet());
		for (var root : roots) {
			var changedSources = new HashSet<String>();
			for (var node : getMembers(root)) {
				if (changedSources.contains(node.target()))
					descendants.add(node.id());
				if (requestIds.contains(node.id()) || descendants.contains(node.id()))
					changedSources.add(node.source());
			}
		}
		return descendants;
	}

	/** Include the ancestors needed to calculate the selected PRs' previews, in parent-first order. */
	public List<Node> getMergePathNodes(Long rootId, Set<Long> requestIds) {
		var members = getMembers(rootId);
		var paths = new ArrayDeque<Node>();
		var parentBranches = new HashSet<String>();
		for (var it = members.listIterator(members.size()); it.hasPrevious();) {
			var node = it.previous();
			if (requestIds.contains(node.id()) || parentBranches.contains(node.source())) {
				paths.addFirst(node);
				parentBranches.add(node.target());
			}
		}
		return List.copyOf(paths);
	}

	/** A changed parent affects the entire landing path below it, even where the immediate parent is the same. */
	public Set<Long> changedMergePaths(PullRequestStackGraph previous) {
		var ids = new HashSet<>(byId.keySet());
		ids.addAll(previous.byId.keySet());
		ids.removeIf(id -> Objects.equals(mergeDependency(id), previous.mergeDependency(id)));
		var priorDescendants = previous.getDescendants(ids);
		ids.addAll(getDescendants(ids));
		ids.addAll(priorDescendants);
		return ids;
	}

	private record MergeDependency(String target, @Nullable String trunk, @Nullable Long parentId,
								   @Nullable Set<StackError> errors) {}

	private @Nullable MergeDependency mergeDependency(Long id) {
		var node = byId.get(id);
		if (node == null)
			return null;
		var membership = memberships.get(node);
		if (hasStack(membership) && !errors.containsKey(node)) {
			var parent = membership.parents().get(node);
			return new MergeDependency(node.target(), membership.trunk(), parent != null ? parent.id() : null, null);
		}
		return new MergeDependency(node.target(), null, null, errors.get(node));
	}

	private static boolean hasStack(@Nullable Membership membership) {
		return membership != null && membership.members().size() > 1;
	}

	private PullRequestStack getStack(Node node) {
		return stacks.computeIfAbsent(node, this::buildStack);
	}

	private PullRequestStack buildStack(Node node) {
		var membership = memberships.get(node);
		var stackErrors = List.copyOf(errors.getOrDefault(node, Set.of()));
		if (membership != null) {
			var path = new ArrayDeque<Node>();
			for (var current = node; current != null; current = membership.parents().get(current))
				path.addFirst(current);
			return new PullRequestStack(membership.trunk(), stackErrors, List.copyOf(path), membership.members());
		}
		if (!stackErrors.isEmpty())
			return new PullRequestStack(null, stackErrors, List.of(), List.of());
		return PullRequestStack.ORDINARY;
	}

	private record Frame(Node node, Iterator<Node> children) {
	}

	private record Membership(String trunk, Map<Node, Node> parents, List<Node> members) {
	}

}
