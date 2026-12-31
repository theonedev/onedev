package io.onedev.server.markdown;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;

import com.vladsch.flexmark.ast.Link;

import io.onedev.server.web.component.markdown.SourcePositionTrackExtension;

class DefaultMarkdownServiceTest {

	private final MarkdownService service = new DefaultMarkdownService(null, Set.of(), Set.of(new CodeProcessor()));

	@Test
	void stripsUnapprovedDataAttributesAndPreservesSourcePositions() {
		var renderer = new DefaultMarkdownService(null, Set.of(new SourcePositionTrackExtension()), Set.of());
		var markdown = "Hello <span data-tippy-content='<b>tip</b>' data-tippy-allowhtml='true' "
				+ "data-tippy-showoncreate='true' data-custom='value'>note</span>";
		var html = Jsoup.parseBodyFragment(renderer.renderHtml(markdown, null, null, null));

		var span = html.selectFirst("span");
		assertEquals("note", span.text());
		assertTrue(span.dataset().isEmpty());
		var paragraph = html.selectFirst("p");
		assertEquals("0", paragraph.attr("data-sourcestart"));
		assertEquals(String.valueOf(markdown.length()), paragraph.attr("data-sourceend"));
	}

	@Test
	void rendersFrontMatterAsATableWithoutAddingHeadings() {
		var yaml = """
				title: '<b>Notes</b>'
				tags: [todo, docs]
				author:
				  name: '@someone'
				description: |
				  # Heading
				  ---
				""";
		var markdown = "---\n" + yaml + "---\n# Notes\n\n**Body**";
		var html = Jsoup.parseBodyFragment(service.renderHtml(markdown, null, null, null));

		var rows = html.select("table.front-matter > tbody > tr");
		assertEquals(List.of("title", "tags", "author", "description"),
				html.select("table.front-matter > tbody > tr > th").eachText());
		assertEquals("<b>Notes</b>", rows.get(0).selectFirst("td").text());
		assertEquals(List.of("todo", "docs"), rows.get(1).select("li").eachText());
		assertEquals("name", rows.get(2).selectFirst("table th").text());
		assertEquals("@someone", rows.get(2).selectFirst("table td").text());
		assertTrue(new MentionParser().parseMentions(html).isEmpty());
		assertEquals("# Heading\n---\n", rows.get(3).selectFirst("td").wholeText());
		assertTrue(html.select("pre, hr, b, h2").isEmpty());
		assertEquals(1, html.select("h1").size());
		assertEquals("Notes", html.selectFirst("h1").text());
		assertEquals("Body", html.selectFirst("strong").text());
	}

	@Test
	void preservesLinkOffsetsAndIgnoresLinksInsideMetadata() {
		var markdown = "\uFEFF---\r\ntitle: '[ignore](metadata)'\r\n...\r\n[link](body)";
		var document = service.parse(markdown);
		assertEquals(markdown, document.getChars().toString());
		var links = new ArrayList<Link>();
		for (var node : document.getDescendants()) {
			if (node instanceof Link link)
				links.add(link);
		}
		assertEquals(1, links.size());
		assertEquals(markdown.indexOf("body"), links.get(0).getUrl().getStartOffset());
	}

	@Test
	void leavesOrdinaryAndUnclosedMarkdownAlone() {
		for (var markdown : new String[] {
				"---\nHeading\n---",
				"---\ntitle: [unfinished\n---",
				"---\ntitle: \"\\UFFFFFFFF\"\n---",
				"---\ntitle: Notes",
				"Intro\n\n---\ntitle: Notes\n---"
		}) {
			var html = Jsoup.parseBodyFragment(service.renderRawHtml(markdown));
			assertTrue(html.select("table, code").isEmpty());
			assertEquals(1, html.select("hr").size());
		}
	}
}
