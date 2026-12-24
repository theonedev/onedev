package io.onedev.server.web.component.diff;

import static io.onedev.server.web.component.diff.DiffExpandSupport.Direction.DOWN;
import static io.onedev.server.web.component.diff.DiffExpandSupport.Direction.UP;
import static java.util.stream.IntStream.range;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.onedev.server.util.diff.DiffBlock;
import io.onedev.server.util.diff.DiffMatchPatch.Operation;
import io.onedev.server.web.util.DiffPlanarRange;

public class DiffExpandSupportTest {

	private final DiffExpandSupport support = new DiffExpandSupport();

	@Test
	public void shouldExpandMiddleBlockIndependently() {
		var blocks = middleBlock(100);
		var initial = render(blocks, 1);
		assertEquals(List.of(0, 1, 2, 97, 98, 99), initial.lines);
		assertEquals(List.of(new Expander(1, 94, true, true)), initial.expanders);

		var first = expand(blocks, 1, DOWN);
		assertEquals(range(3, 33).boxed().toList(), first.lines);
		assertEquals(List.of(new Expander(1, 64, true, true)), first.expanders);

		// Expanding down keeps both controls available even past the block midpoint.
		var second = expand(blocks, 1, DOWN);
		assertEquals(range(33, 63).boxed().toList(), second.lines);
		assertEquals(List.of(new Expander(1, 34, true, true)), second.expanders);

		var third = expand(blocks, 1, UP);
		assertEquals(range(67, 97).boxed().toList(), third.lines);
		assertEquals(List.of(new Expander(1, 4, true, true)), third.expanders);
	}

	@Test
	public void shouldExposeUpControlForFirstBlockAndDownControlForLastBlock() {
		var blocks = List.of(equal(0, 0, 40), new DiffBlock<>(Operation.INSERT, List.of("new"), 40, 40),
				equal(40, 41, 40));
		assertEquals(List.of(new Expander(0, 37, false, true)), render(blocks, 0).expanders);
		assertEquals(List.of(new Expander(2, 37, true, false)), render(blocks, 2).expanders);
	}

	@Test
	public void shouldRemoveExpanderWhenSidesMeet() {
		var blocks = middleBlock(40);
		expand(blocks, 1, DOWN);
		var last = expand(blocks, 1, DOWN);
		assertEquals(range(33, 37).boxed().toList(), last.lines);
		assertTrue(last.expanders.isEmpty());
	}

	@Test
	public void shouldRevealCommentWithIndependentGapsAndPreserveExpansionOnRender() {
		var blocks = middleBlock(100);
		// The first block inserts two lines, so new rows 50-52 correspond to offsets 48-50.
		support.reveal(blocks, new DiffPlanarRange(false, 50, 0, 52, 1));
		var initial = render(blocks, 1);
		assertEquals(List.of(0, 1, 2, 45, 46, 47, 48, 49, 50, 51, 52, 53, 97, 98, 99), initial.lines);
		assertEquals(range(45, 54).boxed().toList(), initial.expanded);
		assertEquals(List.of(new Expander(1, 42, true, true), new Expander(4, 43, true, true)), initial.expanders);

		assertEquals(range(15, 45).boxed().toList(), expand(blocks, 1, UP).lines);
		assertEquals(range(54, 84).boxed().toList(), expand(blocks, 4, DOWN).lines);
		assertEquals(range(15, 84).boxed().toList(), render(blocks, 1).expanded);
		assertTrue(expand(blocks, 1, DOWN).expanders.isEmpty());
		assertTrue(expand(blocks, 4, UP).expanders.isEmpty());
		assertEquals(range(0, 100).boxed().toList(), render(blocks, 1).lines);
	}

	@Test
	public void shouldMergeOldSideCommentWithAdjacentHunk() {
		var blocks = List.of(new DiffBlock<>(Operation.INSERT, List.of("new"), 0, 0), equal(0, 1, 40));
		support.reveal(blocks, new DiffPlanarRange(true, 4, 0, 5, 1));
		var result = render(blocks, 1);
		assertEquals(range(0, 9).boxed().toList(), result.lines);
		assertEquals(List.of(new Expander(1, 31, true, false)), result.expanders);
	}

	@Test
	public void shouldAllowExpansionTowardsTheCommentInFirstAndLastBlocks() {
		var blocks = List.of(equal(0, 0, 100), new DiffBlock<>(Operation.INSERT, List.of("new"), 100, 100),
				equal(100, 101, 100));
		support.reveal(blocks, new DiffPlanarRange(false, 50, 0, 50, 1));
		assertEquals(List.of(new Expander(0, 47, false, true), new Expander(3, 43, true, true)),
				render(blocks, 0).expanders);
		assertEquals(range(54, 84).boxed().toList(), expand(blocks, 3, DOWN).lines);

		var last = new DiffExpandSupport();
		last.reveal(blocks, new DiffPlanarRange(false, 151, 0, 151, 1));
		var callback = new Callback();
		last.appendEquals(new StringBuilder(), blocks, 2, callback);
		assertEquals(List.of(new Expander(2, 44, true, true), new Expander(5, 46, true, false)),
				callback.expanders);
	}

	@Test
	public void shouldRevealRangeAcrossChangesAndKeepOuterGaps() {
		var blocks = List.of(equal(0, 0, 40), new DiffBlock<>(Operation.INSERT, List.of("new"), 40, 40),
				equal(40, 41, 40));
		support.reveal(blocks, new DiffPlanarRange(false, 33, 0, 48, 1));
		var first = render(blocks, 0);
		var last = render(blocks, 2);
		assertEquals(range(30, 40).boxed().toList(), first.lines);
		assertEquals(range(0, 11).boxed().toList(), last.lines);
		assertEquals(List.of(new Expander(0, 30, false, true)), first.expanders);
		assertEquals(List.of(new Expander(2, 29, true, false)), last.expanders);
	}

	private Callback render(List<DiffBlock<String>> blocks, int index) {
		var callback = new Callback();
		support.appendEquals(new StringBuilder(), blocks, index, callback);
		return callback;
	}

	private Callback expand(List<DiffBlock<String>> blocks, int id, DiffExpandSupport.Direction direction) {
		var callback = new Callback();
		support.expand(new StringBuilder(), blocks, id, direction, callback);
		return callback;
	}

	private static List<DiffBlock<String>> middleBlock(int size) {
		return List.of(new DiffBlock<>(Operation.INSERT, List.of("a", "b"), 0, 0), equal(0, 2, size),
				new DiffBlock<>(Operation.DELETE, List.of("old"), size, size + 2));
	}

	private static DiffBlock<String> equal(int oldStart, int newStart, int size) {
		return new DiffBlock<>(Operation.EQUAL, range(0, size).mapToObj(String::valueOf).toList(), oldStart, newStart);
	}

	private record Expander(int id, int skipped, boolean down, boolean up) {}

	private static class Callback implements DiffExpandSupport.ExpandCallback {

		private final List<Integer> lines = new ArrayList<>();
		private final List<Integer> expanded = new ArrayList<>();
		private final List<Expander> expanders = new ArrayList<>();

		@Override
		public void appendEqual(StringBuilder builder, DiffBlock<String> block, int lineIndex, boolean expanded) {
			lines.add(lineIndex);
			if (expanded)
				this.expanded.add(lineIndex);
		}

		@Override
		public void appendExpander(StringBuilder builder, int gapId, int skippedLines,
				boolean canExpandDown, boolean canExpandUp) {
			expanders.add(new Expander(gapId, skippedLines, canExpandDown, canExpandUp));
		}
	}
}
