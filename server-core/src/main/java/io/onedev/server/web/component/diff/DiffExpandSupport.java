package io.onedev.server.web.component.diff;

import static io.onedev.server.web.WebConstants.DIFF_CONTEXT_SIZE;
import static io.onedev.server.web.WebConstants.DIFF_EXPAND_SIZE;

import java.io.Serializable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.onedev.server.util.diff.DiffBlock;
import io.onedev.server.util.diff.DiffMatchPatch.Operation;
import io.onedev.server.web.util.DiffPlanarRange;

public class DiffExpandSupport implements Serializable {

	// A comment can split a block's hidden lines into two independently expandable gaps.
	private final Map<Integer, Gap> gaps = new HashMap<>();

	private record Gap(int from, int to) implements Serializable {
		// Block-relative line indices, with an exclusive upper bound.
		boolean contains(int line) {
			return line >= from && line < to;
		}
	}

	public enum Direction {
		DOWN, UP;

		public static Direction fromString(String value) {
			for (Direction direction : values()) {
				if (direction.name().equalsIgnoreCase(value))
					return direction;
			}
			return DOWN;
		}
	}

	private static Gap defaultGap(int index, int size, int totalBlocks) {
		int from = index == 0 ? 0 : Math.min(size, DIFF_CONTEXT_SIZE);
		int to = index == totalBlocks - 1 ? size : Math.max(from, size - DIFF_CONTEXT_SIZE);
		return new Gap(from, to);
	}

	/**
	 * Expose the open comment and its context without expanding intervening lines.
	 * The first gap uses the block index. A second gap uses the same index offset
	 * by the block count so both controls keep stable ids during expansion.
	 */
	public void reveal(List<DiffBlock<String>> blocks, DiffPlanarRange range) {
		for (int i = 0; i < blocks.size(); i++) {
			var block = blocks.get(i);
			if (block.getOperation() != Operation.EQUAL)
				continue;
			int start = range.isLeftSide() ? block.getOldStart() : block.getNewStart();
			var gap = defaultGap(i, block.getElements().size(), blocks.size());
			int from = Math.max(gap.from, range.getFromRow() - start - DIFF_CONTEXT_SIZE);
			int to = Math.min(gap.to, range.getToRow() - start + 1 + DIFF_CONTEXT_SIZE);
			if (from >= to)
				continue;
			if (from == gap.from) {
				gaps.put(i, new Gap(to, gap.to));
			} else {
				gaps.put(i, new Gap(gap.from, from));
				if (to < gap.to)
					gaps.put(i + blocks.size(), new Gap(to, gap.to));
			}
		}
	}

	public void appendEquals(StringBuilder builder, List<DiffBlock<String>> blocks, int index, ExpandCallback callback) {
		var block = blocks.get(index);
		int size = block.getElements().size();
		var original = defaultGap(index, size, blocks.size());
		var gap = gaps.getOrDefault(index, original);
		appendLines(builder, block, 0, gap.from, original, callback);
		appendGap(builder, index, gap, size, callback);
		int secondId = index + blocks.size();
		var second = gaps.get(secondId);
		if (second != null) {
			appendLines(builder, block, gap.to, second.from, original, callback);
			appendGap(builder, secondId, second, size, callback);
			gap = second;
		}
		appendLines(builder, block, gap.to, size, original, callback);
	}

	/** Render only the replacement for the clicked expander. */
	public void expand(StringBuilder builder, List<DiffBlock<String>> blocks, int gapId, Direction direction,
			ExpandCallback callback) {
		int index = gapId < blocks.size() ? gapId : gapId - blocks.size();
		var block = blocks.get(index);
		int size = block.getElements().size();
		var original = defaultGap(index, size, blocks.size());
		var previous = gaps.getOrDefault(gapId, original);
		var gap = direction == Direction.DOWN
				? new Gap(Math.min(previous.from + DIFF_EXPAND_SIZE, previous.to), previous.to)
				: new Gap(previous.from, Math.max(previous.from, previous.to - DIFF_EXPAND_SIZE));
		gaps.put(gapId, gap);
		appendLines(builder, block, previous.from, gap.from, original, callback);
		appendGap(builder, gapId, gap, size, callback);
		appendLines(builder, block, gap.to, previous.to, original, callback);
	}

	private void appendLines(StringBuilder builder, DiffBlock<String> block, int from, int to, Gap original,
			ExpandCallback callback) {
		for (int i = from; i < to; i++)
			callback.appendEqual(builder, block, i, original.contains(i));
	}

	private void appendGap(StringBuilder builder, int gapId, Gap gap, int size, ExpandCallback callback) {
		if (gap.from < gap.to)
			callback.appendExpander(builder, gapId, gap.to - gap.from, gap.from > 0, gap.to < size);
	}

	public interface ExpandCallback {
		void appendEqual(StringBuilder builder, DiffBlock<String> block, int lineIndex, boolean expanded);

		void appendExpander(StringBuilder builder, int gapId, int skippedLines,
				boolean canExpandDown, boolean canExpandUp);
	}
}
