package io.onedev.server.event.project.pullrequest;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import io.onedev.server.OneDev;
import io.onedev.server.event.project.CodeSnippetSupport;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestChange;
import io.onedev.server.model.PullRequestComment;
import io.onedev.server.model.User;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.notification.ActivityDetail;
import io.onedev.server.notification.HtmlTextRenderer;
import io.onedev.server.notification.NotificationBody;
import io.onedev.server.notification.NotificationRenderer;
import io.onedev.server.service.PullRequestChangeService;
import io.onedev.server.service.PullRequestCommentService;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.CodeCommentDraft;
import io.onedev.server.util.commenttext.MarkdownText;

public class PullRequestCodeCommentDraftsPublished extends PullRequestEvent implements CodeSnippetSupport {

	@Serial
	private static final long serialVersionUID = 1L;

	private final Long changeId;

	private final Long noteId;

	private final List<CodeCommentDraft> drafts;

	private transient List<MarkdownText> draftTexts;

	private transient ActivityDetail detail;

	private transient NotificationBody bodyWithCode;

	public PullRequestCodeCommentDraftsPublished(User author, Date date, PullRequest request,
			@Nullable PullRequestChange change, @Nullable PullRequestComment note, List<CodeCommentDraft> drafts) {
		super(author, date, request);
		changeId = change != null ? change.getId() : null;
		noteId = note != null ? note.getId() : null;
		this.drafts = List.copyOf(drafts);
	}

	@Override
	public @Nullable PullRequestChange getChange() {
		return changeId != null ? OneDev.getInstance(PullRequestChangeService.class).load(changeId) : null;
	}

	public @Nullable PullRequestComment getNote() {
		return noteId != null ? OneDev.getInstance(PullRequestCommentService.class).load(noteId) : null;
	}

	@Override
	public String getUrl() {
		var change = getChange();
		if (change != null)
			return OneDev.getInstance(UrlService.class).urlFor(change, true);
		var note = getNote();
		if (note != null)
			return OneDev.getInstance(UrlService.class).urlFor(note, true);
		return super.getUrl() + "/code-comments";
	}

	public List<CodeCommentDraft> getDrafts() {
		return drafts;
	}

	public Set<Long> getThreadIds() {
		return drafts.stream().map(CodeCommentDraft::commentId).collect(Collectors.toSet());
	}

	@Override
	protected @Nullable MarkdownText newCommentText() {
		var note = getNote();
		return note != null ? new MarkdownText(getProject(), note.getContent()) : null;
	}

	public List<MarkdownText> draftTexts() {
		if (draftTexts == null)
			draftTexts = drafts.stream().map(it -> new MarkdownText(getProject(), it.content())).toList();
		return draftTexts;
	}

	@Override
	public String getActivityTitle() {
		var change = getChange();
		return change != null ? change.getData().getActivityTitle() : "Commented";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		var comments = drafts.stream().filter(it -> it.replyId() == null).count();
		var replies = drafts.size() - comments;
		var counts = new ArrayList<String>();
		if (comments > 0)
			counts.add(comments + (comments == 1 ? " code comment" : " code comments"));
		if (replies > 0)
			counts.add(replies + (replies == 1 ? " reply" : " replies"));

		var change = getChange();
		var published = "published " + String.join(" and ", counts);
		if (change != null)
			return action(change.getData().getActivityDescription().action() + " and " + published);
		else if (noteId != null)
			return action("commented and " + published);
		else
			return action(published);
	}

	@Override
	public ActivityDescription getShortActivityDescription() {
		var change = getChange();
		return change != null ? change.getData().getShortActivityDescription() : action("commented on code");
	}

	@Override
	public ActivityDetail getActivityDetail() {
		if (detail == null) {
			var renderer = new HtmlTextRenderer();
			renderDrafts(renderer, false);
			detail = renderer.getDetail();
		}
		return detail;
	}

	@Override
	public NotificationBody getBodyWithCode() {
		if (bodyWithCode == null)
			bodyWithCode = CodeSnippetSupport.super.getBodyWithCode();
		return bodyWithCode;
	}

	@Override
	protected void renderDetail(NotificationRenderer renderer, boolean includeCode) {
		// The compact detail also serves as the fallback for oversized channel messages.
		if (includeCode && !drafts.isEmpty())
			renderDrafts(renderer, true);
		else
			renderer.detail(getActivityDetail());
	}

	private void renderDrafts(NotificationRenderer renderer, boolean includeCode) {
		var texts = draftTexts();
		for (int i = 0; i < drafts.size(); i++) {
			var draft = drafts.get(i);
			renderer.file(draft.notificationLabel(), draft.url(true));
			if (includeCode) {
				var snippet = draft.comment().getSnippet();
				if (snippet != null)
					renderer.snippet(snippet);
			}
			renderer.comment(texts.get(i));
		}
	}

}
