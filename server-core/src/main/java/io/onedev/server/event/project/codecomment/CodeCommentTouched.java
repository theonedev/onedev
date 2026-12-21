package io.onedev.server.event.project.codecomment;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.model.Project;
import io.onedev.server.security.SecurityUtils;

public class CodeCommentTouched extends ProjectEvent {
	
	@Serial
	private static final long serialVersionUID = 1L;
	
	public CodeCommentTouched(Project project) {
		super(SecurityUtils.getUser(), new Date(), project);
	}
	
}
