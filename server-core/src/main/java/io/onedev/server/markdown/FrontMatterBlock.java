package io.onedev.server.markdown;

import java.util.HashSet;
import java.util.Set;

import org.yaml.snakeyaml.nodes.CollectionNode;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

import com.vladsch.flexmark.html.HtmlWriter;
import com.vladsch.flexmark.html.renderer.NodeRenderer;
import com.vladsch.flexmark.html.renderer.NodeRendererContext;
import com.vladsch.flexmark.html.renderer.NodeRenderingHandler;
import com.vladsch.flexmark.util.ast.Block;
import com.vladsch.flexmark.util.data.DataHolder;
import com.vladsch.flexmark.util.sequence.BasedSequence;

class FrontMatterBlock extends Block {

	private final MappingNode mapping;

	FrontMatterBlock(BasedSequence chars, MappingNode mapping) {
		super(chars);
		this.mapping = mapping;
	}

	@Override
	public BasedSequence[] getSegments() {
		return EMPTY_SEGMENTS;
	}

	static NodeRenderer newRenderer(DataHolder options) {
		return () -> Set.of(new NodeRenderingHandler<>(FrontMatterBlock.class, FrontMatterBlock::render));
	}

	private void render(NodeRendererContext context, HtmlWriter html) {
		var anchors = new HashSet<Node>();
		anchors.add(mapping);
		html.attr("class", "table front-matter").withAttr().tag("table");
		renderRows(mapping, html, anchors);
		html.tag("/table").line();
	}

	private static void renderRows(MappingNode mapping, HtmlWriter html, Set<Node> anchors) {
		html.tag("tbody");
		for (var entry : mapping.getValue()) {
			html.raw("<tr><th scope=\"row\">");
			renderValue(entry.getKeyNode(), html, anchors);
			html.raw("</th><td>");
			renderValue(entry.getValueNode(), html, anchors);
			html.raw("</td></tr>");
		}
		html.tag("/tbody");
	}

	private static void renderValue(Node node, HtmlWriter html, Set<Node> anchors) {
		// Render aliases literally instead of expanding shared or recursive nodes.
		if (node.getAnchor() != null && !anchors.add(node)) {
			html.tag("code").text("*" + node.getAnchor()).tag("/code");
		} else if (node instanceof ScalarNode scalar) {
			// Keep metadata out of mention, reference and other Markdown processors.
			html.tag("code").openPre().text(scalar.getValue()).closePre().tag("/code");
		} else if (node instanceof CollectionNode<?> collection && collection.getValue().isEmpty()) {
			html.text(node instanceof SequenceNode ? "[]" : "{}");
		} else if (node instanceof SequenceNode sequence) {
			if (sequence.getValue().stream().allMatch(MappingNode.class::isInstance))
				html.raw("<ul class=\"mb-0 list-unstyled\">");
			else
				html.raw("<ul class=\"mb-0 pl-4\">");
			for (var item : sequence.getValue()) {
				html.tag("li");
				renderValue(item, html, anchors);
				html.tag("/li");
			}
			html.raw("</ul>");
		} else if (node instanceof MappingNode nested) {
			html.raw("<table class=\"table table-sm mb-0\">");
			renderRows(nested, html, anchors);
			html.raw("</table>");
		}
	}

}
