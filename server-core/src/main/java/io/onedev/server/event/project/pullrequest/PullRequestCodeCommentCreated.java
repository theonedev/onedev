package io.onedev.server.event.project.pullrequest;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;

import io.onedev.server.OneDev;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.commenttext.CommentText;
import io.onedev.server.util.commenttext.MarkdownText;

public class PullRequestCodeCommentCreated extends PullRequestCodeCommentEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	public PullRequestCodeCommentCreated(PullRequest request, CodeComment comment) {
		super(comment.getUser(), comment.getCreateDate(), request, comment);
	}

	@Override
	protected CommentText newCommentText() {
		return new MarkdownText(getProject(), getComment().getContent());
	}

	@Override
	public String getActivityTitle() {
		return "Commented";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("commented on " + getComment().getFileLocation());
	}

	@Override
	public ActivityDescription getShortActivityDescription() {
		return action("added a code comment");
	}

	@Override
	public String getUrl() {
		return OneDev.getInstance(UrlService.class).urlFor(getComment(), true);
	}

}
