package io.onedev.server.event.project.codecomment;

import java.io.Serial;
import java.util.Date;
import java.util.Set;

import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;

public class CodeCommentStatusChanged extends ProjectEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	private final Set<Long> commentIds;

	public CodeCommentStatusChanged(Project project, User user, Set<Long> commentIds) {
		super(user, new Date(), project);
		this.commentIds = commentIds;
	}

	public Set<Long> getCommentIds() {
		return commentIds;
	}

	@Override
	public boolean isMinor() {
		return true;
	}

}
