package io.onedev.server.util;

import java.util.List;

import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

import io.onedev.server.model.Project;
import io.onedev.server.model.support.Mark;

public record CodeCommentSnippet(int firstLine, List<String> lines, boolean truncated) {

	private static final int MAX_LINES = 3;

	@Nullable
	public static CodeCommentSnippet of(Project project, Mark mark) {
		var blob = project.getBlob(mark.getBlobIdent(), false);
		if (blob == null || blob.getText() == null)
			return null;
		var source = blob.getText().getLines();
		var range = mark.getRange();
		int start = range.getFromRow();
		int end = Math.min(range.getToRow() + 1, start + MAX_LINES);
		if (end > source.size() || blob.isPartial() && end == source.size())
			return null;

		var selected = source.subList(start, end);
		int indent = selected.stream().filter(line -> !line.isBlank())
				.mapToInt(line -> line.length() - line.stripLeading().length()).min().orElse(0);
		var lines = selected.stream()
				.map(line -> line.isBlank() ? "" : StringUtils.stripEnd(line.substring(indent), "\r"))
				.toList();
		return new CodeCommentSnippet(start + 1, lines, end <= range.getToRow());
	}

	/** Numbered source lines with a trailing newline, ready for the destination to escape. */
	public String format() {
		var text = new StringBuilder();
		int number = firstLine;
		int width = Integer.toString(number + lines.size() - 1).length();
		for (var line : lines) {
			var label = Integer.toString(number++);
			text.append(" ".repeat(width - label.length())).append(label).append("  ").append(line).append('\n');
		}
		if (truncated)
			text.append(" ".repeat(width + 2)).append("…\n");
		return text.toString();
	}
}
