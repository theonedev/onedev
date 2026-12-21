package io.onedev.server.event.project.pullrequest;

import static io.onedev.server.model.support.ActivityDescription.statement;

import java.io.Serial;
import java.util.Collection;
import java.util.stream.Collectors;

import io.onedev.server.OneDev;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.EmailAddressService;
import io.onedev.server.service.PullRequestUpdateService;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.User;

public class PullRequestUpdated extends PullRequestEvent {

	@Serial
	private static final long serialVersionUID = 1L;

	private final Long updateId;
	
	private transient Collection<User> committers;
	
	public PullRequestUpdated(PullRequestUpdate update) {
		super(null, update.getDate(), update.getRequest());
		updateId = update.getId();
	}

	public PullRequestUpdate getUpdate() {
		return OneDev.getInstance(PullRequestUpdateService.class).load(updateId);
	}

	@Override
	public String getActivityTitle() {
		return "New commits";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return statement("New commits were added");
	}

	public Collection<User> getCommitters() {
		if (committers == null) {
			committers = getUpdate().getCommits()
				.stream()
				.map(it->OneDev.getInstance(EmailAddressService.class).findByPersonIdent(it.getCommitterIdent()))
				.filter(it -> it!=null && it.isVerified())
				.map(it->it.getOwner())
				.collect(Collectors.toSet());
		}
		return committers;
	}

}
