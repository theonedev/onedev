package io.onedev.server.event.project.codecomment;

import static io.onedev.server.model.support.ActivityDescription.action;

import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.security.SecurityUtils;

import java.io.Serial;
import java.util.Date;

public class CodeCommentReplyDeleted extends CodeCommentEvent {

	private final Long replyId;
	
	@Serial
	private static final long serialVersionUID = 1L;
	
	public CodeCommentReplyDeleted(CodeCommentReply reply) {
		super(SecurityUtils.getUser(), new Date(), reply.getComment());
		this.replyId = reply.getId();
	}
	
	public Long getReplyId() {
		return replyId;
	}

	@Override
	public boolean isMinor() {
		return true;
	}

	@Override
	public String getActivityTitle() {
		return "Reply deleted";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("deleted a reply", "A reply was deleted");
	}

}
