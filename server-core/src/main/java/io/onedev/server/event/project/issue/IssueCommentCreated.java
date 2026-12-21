package io.onedev.server.event.project.issue;

import static io.onedev.server.model.support.ActivityDescription.action;

import io.onedev.server.OneDev;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.IssueCommentService;
import io.onedev.server.service.UrlService;
import io.onedev.server.model.IssueComment;
import io.onedev.server.util.commenttext.CommentText;
import io.onedev.server.util.commenttext.MarkdownText;

import java.io.Serial;
import java.util.Collection;

public class IssueCommentCreated extends IssueEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	private final Long commentId;
	
	private final Collection<String> listeningEmailAddresses;
	
	public IssueCommentCreated(IssueComment comment, Collection<String> listeningEmailAddresses) {
		super(comment.getUser(), comment.getDate(), comment.getIssue());
		commentId = comment.getId();
		this.listeningEmailAddresses = listeningEmailAddresses;
	}

	public IssueComment getComment() {
		return OneDev.getInstance(IssueCommentService.class).load(commentId);
	}

	@Override
	protected CommentText newCommentText() {
		return new MarkdownText(getProject(), getComment().getContent());
	}

	@Override
	public boolean affectsListing() {
		return false;
	}

	public Collection<String> getListeningEmailAddresses() {
		return listeningEmailAddresses;
	}

	@Override
	public String getActivityTitle() {
		return "Commented";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("commented", "A comment was added");
	}

	@Override
	public String getUrl() {
		return OneDev.getInstance(UrlService.class).urlFor(getComment(), true);
	}

}
