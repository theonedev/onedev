package io.onedev.server.event.project.pullrequest;

import static io.onedev.server.model.support.ActivityDescription.action;

import java.io.Serial;
import java.util.Date;

import org.jspecify.annotations.Nullable;

import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.model.support.ActivityDescription;

public class PullRequestLabelRemoved extends PullRequestEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	private final String label;

	public PullRequestLabelRemoved(@Nullable User user, Date date, PullRequest request, String label) {
		super(user, date, request);
		this.label = label;
	}

	public String getLabel() {
		return label;
	}

	@Override
	public String getActivityTitle() {
		return "Label removed";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return action("removed the label '" + label + "'", "The label '" + label + "' was removed");
	}

	@Override
	public boolean isMinor() {
		return true;
	}

}
