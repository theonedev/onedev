package io.onedev.server.event.project;

import java.io.Serial;
import java.util.Date;

import org.jspecify.annotations.Nullable;

import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.model.support.Activity;
import io.onedev.server.model.support.LastActivity;

/** An event that can update the last activity of an issue, pull request, or code comment. */
public abstract class ActivityEvent extends ProjectEvent implements Activity {

	@Serial
	private static final long serialVersionUID = 1L;

	protected ActivityEvent(@Nullable User user, Date date, Project project) {
		super(user, date, project);
	}

	public LastActivity getLastActivity() {
		return new LastActivity(getUser(), getDate(), getShortActivityDescription());
	}

}
