package io.onedev.server.markdown;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.jsoup.nodes.Element;
import org.jspecify.annotations.Nullable;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;

import com.vladsch.flexmark.ext.anchorlink.AnchorLinkExtension;
import com.vladsch.flexmark.ext.autolink.AutolinkExtension;
import com.vladsch.flexmark.ext.definition.DefinitionExtension;
import com.vladsch.flexmark.ext.gfm.tasklist.TaskListExtension;
import com.vladsch.flexmark.ext.gitlab.GitLabExtension;
import com.vladsch.flexmark.ext.tables.TablesExtension;
import com.vladsch.flexmark.ext.toc.TocExtension;
import com.vladsch.flexmark.html.HtmlRenderer;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.Document;
import com.vladsch.flexmark.util.data.MutableDataHolder;
import com.vladsch.flexmark.util.data.MutableDataSet;
import com.vladsch.flexmark.util.misc.Extension;
import com.vladsch.flexmark.util.sequence.BasedSequence;

import io.onedev.server.model.Project;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.HtmlUtils;
import io.onedev.server.web.component.markdown.SuggestionSupport;
import io.onedev.server.web.page.project.blob.render.BlobRenderContext;

@Singleton
public class DefaultMarkdownService implements MarkdownService {

	private static final Pattern FRONT_MATTER = Pattern.compile(
			"\uFEFF?---[ \t]*\\r?\\n(.*?)^(---|\\.\\.\\.)[ \t]*(?:\\r?\\n|\\z)",
			Pattern.MULTILINE | Pattern.DOTALL);
	
	private final UrlService urlService;
	
	private final Set<Extension> contributedExtensions;
	
	private final Set<HtmlProcessor> htmlProcessors;
	
	@Inject
	public DefaultMarkdownService(UrlService urlService, Set<Extension> contributedExtensions,
			Set<HtmlProcessor> htmlProcessors) {
		this.urlService = urlService;
		this.contributedExtensions = contributedExtensions;
		this.htmlProcessors = htmlProcessors;
	}

	private MutableDataHolder setupOptions() {
		List<Extension> extensions = new ArrayList<>();
		extensions.add(AnchorLinkExtension.create());
		extensions.add(TablesExtension.create());
		extensions.add(TaskListExtension.create());
		extensions.add(DefinitionExtension.create());
		extensions.add(TocExtension.create());
		extensions.add(AutolinkExtension.create());
		extensions.add(GitLabExtension.create());
		extensions.add(CalloutExtension.create());
		extensions.addAll(contributedExtensions);

		return new MutableDataSet()
				.set(HtmlRenderer.GENERATE_HEADER_ID, true)
				.set(AnchorLinkExtension.ANCHORLINKS_SET_NAME, true)
				.set(AnchorLinkExtension.ANCHORLINKS_WRAP_TEXT, false)
				.set(AnchorLinkExtension.ANCHORLINKS_TEXT_PREFIX, "<span class='header-anchor'></span>")
				.set(Parser.SPACE_IN_LINK_URLS, true)
				.set(TablesExtension.COLUMN_SPANS, false)
				.set(TablesExtension.APPEND_MISSING_COLUMNS, true)
				.set(TablesExtension.DISCARD_EXTRA_COLUMNS, true)
				.set(TablesExtension.HEADER_SEPARATOR_COLUMN_MATCH, true)
				.set(TablesExtension.CLASS_NAME, "table")
				.set(Parser.EXTENSIONS, extensions);
	}
	
	@Override
	public Document parse(String markdown) {
		var parser = Parser.builder(setupOptions()).build();
		var matcher = FRONT_MATTER.matcher(markdown);
		if (matcher.lookingAt() && parseYaml(matcher.group(1)) instanceof MappingNode mapping) {
			// Keep source offsets intact for editor previews and link replacements.
			var source = BasedSequence.of(markdown);
			var document = parser.parse(source.subSequence(matcher.end()));
			document.setChars(source);
			document.prependChild(new FrontMatterBlock(source.subSequence(0, matcher.end(2)), mapping));
			return document;
		}
		return parser.parse(markdown);
	}

	@Nullable
	private static Node parseYaml(String text) {
		// A pair of thematic breaks can also surround ordinary Markdown.
		try {
			return new Yaml().compose(new StringReader(text));
		} catch (YAMLException | NumberFormatException e) {
			return null;
		}
	}

	@Override
	public String renderRawHtml(String markdown) {
		var document = parse(markdown);
		var builder = HtmlRenderer.builder(document);
		if (document.getFirstChild() instanceof FrontMatterBlock)
			builder.nodeRendererFactory(FrontMatterBlock::newRenderer);
		return builder.build().render(document);
	}
	
	@Override
	public String renderHtml(String markdown, @Nullable Project project, @Nullable BlobRenderContext blobRenderContext,
			@Nullable SuggestionSupport suggestionSupport) {
		return processHtml(renderRawHtml(markdown), project, blobRenderContext, suggestionSupport, false);
	}

	@Override
	public String convertToExternal(String rawHtml, @Nullable Project project) {
		return processHtml(rawHtml, project, null, null, true);
	}

	private String processHtml(String rawHtml, @Nullable Project project, @Nullable BlobRenderContext blobRenderContext,
			@Nullable SuggestionSupport suggestionSupport, boolean forExternal) {
		var doc = HtmlUtils.sanitize(HtmlUtils.parse(rawHtml));
		for (var htmlProcessor: htmlProcessors)
			htmlProcessor.process(doc, project, blobRenderContext, suggestionSupport, forExternal);

		if (forExternal) {
			for (Element element: doc.body().getElementsByTag("img")) {
				element.attr("src", urlService.toExternalUrl(element.attr("src")));
				String style = element.attr("style");
				if (!style.endsWith(";"))
					style += ";";
				style += "max-width:100%";
				element.attr("style", style);
			}
			for (Element element: doc.body().getElementsByTag("a"))
				element.attr("href", urlService.toExternalUrl(element.attr("href")));
		}
		doc.outputSettings().prettyPrint(false);
		return doc.body().html();
	}

}
