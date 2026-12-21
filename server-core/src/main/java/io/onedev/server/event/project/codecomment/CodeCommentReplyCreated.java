package io.onedev.server.event.project.codecomment;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;

import io.onedev.server.OneDev;
import io.onedev.server.event.project.CodeSnippetSupport;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.commenttext.CommentText;
import io.onedev.server.util.commenttext.MarkdownText;

public class CodeCommentReplyCreated extends CodeCommentEvent implements CodeSnippetSupport.SingleComment {

	@Serial
	private static final long serialVersionUID = 1L;

	public static final ActivityDescription DESCRIPTION =
			action("replied", "A reply was added");

	private final Long replyId;
	
	public CodeCommentReplyCreated(CodeCommentReply reply) {
		super(reply.getUser(), reply.getDate(), reply.getComment());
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
		return "Reply added";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return DESCRIPTION;
	}

	@Override
	public String getUrl() {
		return OneDev.getInstance(UrlService.class).urlFor(getReply(), true);
	}

}
