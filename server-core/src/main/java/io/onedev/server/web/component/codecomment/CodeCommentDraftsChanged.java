package io.onedev.server.web.component.codecomment;

import java.util.List;

import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.event.Broadcast;

import io.onedev.server.util.CodeCommentDraft;
import io.onedev.server.web.util.AjaxPayload;

public class CodeCommentDraftsChanged extends AjaxPayload {

	private final List<CodeCommentDraft> deletedDrafts;

	private CodeCommentDraftsChanged(AjaxRequestTarget target, List<CodeCommentDraft> deletedDrafts) {
		super(target);
		this.deletedDrafts = deletedDrafts;
	}

	public List<CodeCommentDraft> getDeletedDrafts() {
		return deletedDrafts;
	}

	public static void send(AjaxRequestTarget target) {
		send(target, List.of());
	}

	public static void send(AjaxRequestTarget target, List<CodeCommentDraft> deletedDrafts) {
		var page = target.getPage();
		page.send(page, Broadcast.BREADTH, new CodeCommentDraftsChanged(target, deletedDrafts));
	}

}
