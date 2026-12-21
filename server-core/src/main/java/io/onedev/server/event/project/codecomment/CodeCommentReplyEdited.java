package io.onedev.server.event.project.codecomment;

import static io.onedev.server.model.support.ActivityDescription.action;

import io.onedev.server.OneDev;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.security.SecurityUtils;

import java.io.Serial;
import java.util.Date;

public class CodeCommentReplyEdited extends CodeCommentEvent {

	@Serial
	private static final long serialVersionUID = 1L;
	
	private final Long replyId;
	
	public CodeCommentReplyEdited(CodeCommentReply reply) {
		super(SecurityUtils.getAuthUser(), new Date(), reply.getComment());
		this.replyId = reply.getId();
	}
	
	public CodeCommentReply getReply() {
		return OneDev.getInstance(CodeCommentReplyService.class).load(replyId);
	}

	@Override
	public boolean isMinor() {
		return true;
	}

	@Override
	public String getActivityTitle() {
		return "Reply edited";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("edited a reply", "A reply was edited");
	}

}
