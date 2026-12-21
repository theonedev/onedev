package io.onedev.server.event.project.pullrequest;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;

import io.onedev.server.OneDev;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.service.UrlService;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.PullRequest;
import io.onedev.server.util.commenttext.CommentText;
import io.onedev.server.util.commenttext.MarkdownText;

public class PullRequestCodeCommentReplyCreated extends PullRequestCodeCommentEvent {

	@Serial
	private static final long serialVersionUID = 1L;
	
	private final Long replyId;
	
	public PullRequestCodeCommentReplyCreated(PullRequest request, CodeCommentReply reply) {
		super(reply.getUser(), reply.getDate(), request, reply.getComment());
		replyId = reply.getId();
	}

	public CodeCommentReply getReply() {
		return OneDev.getInstance(CodeCommentReplyService.class).load(replyId);
	}

	@Override
	protected CommentText newCommentText() {
		return new MarkdownText(getProject(), getReply().getContent());
	}

	@Override
	public String getActivityTitle() {
		return "Replied";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("replied to a comment on " + getComment().getFileLocation());
	}

	@Override
	public ActivityDescription getShortActivityDescription() {
		return action("replied to a code comment");
	}

	@Override
	public String getUrl() {
		return OneDev.getInstance(UrlService.class).urlFor(getReply(), true);
	}

}
