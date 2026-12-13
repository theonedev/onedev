package io.onedev.server.model.support.pullrequest;

import io.onedev.server.model.support.pullrequest.PullRequestStack.Node;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PullRequestStackGraphTest {

	@Test
	void nearestTrunkSeparatesStacksAndKeepsSiblingsTogether() {
		var root = node(1, "core", "main");
		var middleTrunk = node(2, "stable", "core");
		var sibling = node(3, "api", "core");
		var downstreamRoot = node(4, "docs", "stable");
		var downstreamChild = node(5, "examples", "docs");
		var graph = new PullRequestStackGraph(1L, List.of(root, middleTrunk, sibling, downstreamRoot, downstreamChild),
				Set.of("main", "stable"));

		assertEquals("main", graph.getStack(2L).trunk());
		assertEquals(List.of(root, middleTrunk, sibling), graph.getStack(3L).members());
		assertEquals(List.of(root, sibling), graph.getStack(3L).path());
		assertEquals("stable", graph.getStack(5L).trunk());
		assertEquals(List.of(downstreamRoot, downstreamChild), graph.getStack(5L).path());
		assertEquals(4L, graph.getReconciliationRoot(5L));
	}

	@Test
	void directPullRequestsWithTheSameSourceAndNoChildrenAreOrdinary() {
		var main = node(1, "hotfix", "main");
		var release = node(2, "hotfix", "release");
		var graph = new PullRequestStackGraph(1L, List.of(main, release), Set.of("main", "release"));

		assertFalse(graph.getStack(1L).isStacked());
		assertNull(graph.getStack(1L).error());
		assertNull(graph.getStack(2L).error());
	}

	@Test
	void ambiguityDisablesTheAffectedStackAndKeepsTheStandaloneTrunkPullRequestOrdinary() {
		var root = node(1, "core", "main");
		var child = node(2, "api", "core");
		var direct = node(3, "api", "release");
		var alternate = node(4, "api", "experimental");
		var graph = new PullRequestStackGraph(1L, List.of(root, child, direct, alternate), Set.of("main", "release"));

		for (var node : List.of(root, child, alternate)) {
			var error = graph.getStack(node.id()).error();
			assertTrue(error.contains("#2"));
			assertTrue(error.contains("#3"));
			assertTrue(error.contains("#4"));
			assertEquals(node.id(), graph.getReconciliationRoot(node.id()));
		}
		assertNull(graph.getStack(direct.id()).error());
	}

	@Test
	void distinguishesCyclesThatReachATrunkFromPureCycles() {
		var root = node(1, "feature", "main");
		var trunkCycle = node(2, "main", "feature");
		var first = node(3, "one", "two");
		var second = node(4, "two", "one");
		var graph = new PullRequestStackGraph(1L, List.of(root, trunkCycle, first, second), Set.of("main"));

		assertTrue(graph.getStack(root.id()).error().contains("cycle"));
		assertTrue(graph.getStack(trunkCycle.id()).error().contains("cycle"));
		assertEquals(PullRequestStack.ORDINARY, graph.getStack(first.id()));
		assertEquals(PullRequestStack.ORDINARY, graph.getStack(second.id()));
	}

	@Test
	void mergeNotificationsFollowChangedLandingPathsAcrossSnapshots() {
		var root = node(1, "core", "main");
		var sibling = node(2, "docs", "core");
		var child = node(3, "api", "core");
		var grandchild = node(4, "web", "api");
		var previous = new PullRequestStackGraph(1L, List.of(root, sibling, child, grandchild), Set.of("main"));

		assertEquals(Set.of(2L, 3L, 4L), previous.getDescendants(Set.of(1L, 3L)));
		assertEquals(Set.of(2L, 3L, 4L), previous.getDescendants(Set.of(1L)));
		assertEquals(Set.of(4L), previous.getDescendants(Set.of(3L)));
		assertEquals(List.of(root, child, grandchild), previous.getMergePathNodes(1L, Set.of(3L, 4L)));
		var moved = previous.withNodes(List.of(root, sibling, node(3, "api", "docs"), grandchild));
		assertEquals(Set.of(3L, 4L), moved.changedMergePaths(previous));
		var removed = previous.withNodes(List.of(root, child, grandchild));
		assertEquals(Set.of(2L), removed.changedMergePaths(previous));
		assertEquals(Set.of(2L), previous.changedMergePaths(removed));
		var ambiguous = previous.withNodes(List.of(root, sibling, child, grandchild, node(5, "api", "other")));
		assertEquals(Set.of(1L, 2L, 3L, 4L, 5L), ambiguous.changedMergePaths(previous));
		assertEquals(Set.of(1L, 2L, 3L, 4L), previous.withTrunks(Set.of("main", "core")).changedMergePaths(previous));
	}

	private static Node node(long number, String source, String target) {
		return new Node(number, number, source, target, source);
	}
}
