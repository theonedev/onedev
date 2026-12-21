package io.onedev.server.web.component.codecomment;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.event.Broadcast;

import io.onedev.server.util.CodeCommentDraft;
import io.onedev.server.web.util.AjaxPayload;

public class CodeCommentDraftsChanged extends AjaxPayload {

	private final Set<Long> publishedThreadIds;

	private final List<CodeCommentDraft> deletedDrafts;

	private CodeCommentDraftsChanged(AjaxRequestTarget target, Set<Long> publishedThreadIds, List<CodeCommentDraft> deletedDrafts) {
		super(target);
		this.publishedThreadIds = publishedThreadIds;
		this.deletedDrafts = deletedDrafts;
	}

	public boolean hasPublishedDrafts() {
		return !publishedThreadIds.isEmpty();
	}

	public boolean hasPublishedDrafts(Long commentId) {
		return publishedThreadIds.contains(commentId);
	}

	public List<CodeCommentDraft> getDeletedDrafts() {
		return deletedDrafts;
	}

	public static void send(AjaxRequestTarget target) {
		send(target, Set.of(), List.of());
	}

	public static void sendPublished(AjaxRequestTarget target, List<CodeCommentDraft> drafts) {
		send(target, drafts.stream().map(CodeCommentDraft::commentId).collect(Collectors.toSet()), List.of());
	}

	public static void sendDeleted(AjaxRequestTarget target, List<CodeCommentDraft> drafts) {
		send(target, Set.of(), drafts);
	}

	private static void send(AjaxRequestTarget target, Set<Long> publishedThreadIds, List<CodeCommentDraft> deletedDrafts) {
		var page = target.getPage();
		page.send(page, Broadcast.BREADTH, new CodeCommentDraftsChanged(target, publishedThreadIds, deletedDrafts));
	}

}
