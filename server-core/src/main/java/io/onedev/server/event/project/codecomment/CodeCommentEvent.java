package io.onedev.server.event.project.codecomment;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.OneDev;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.UrlService;
import io.onedev.server.event.project.ActivityEvent;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.User;

public abstract class CodeCommentEvent extends ActivityEvent {

	@Serial
	private static final long serialVersionUID = 1L;
	
	private final Long commentId;
	
	public CodeCommentEvent(User user, Date date, CodeComment comment) {
		super(user, date, comment.getProject());
		commentId = comment.getId();
	}

	public CodeComment getComment() {
		return OneDev.getInstance(CodeCommentService.class).load(commentId);
	}

	@Override
	public String getUrl() {
		return OneDev.getInstance(UrlService.class).urlFor(getComment(), true);
	}
	
}
