package io.onedev.server.event.project.pullrequest;

import static io.onedev.server.model.support.ActivityDescription.statement;

import java.io.Serial;
import java.util.Date;

import io.onedev.server.OneDev;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.service.BuildService;
import io.onedev.server.model.Build;

public class PullRequestBuildEvent extends PullRequestEvent {

	@Serial
	private static final long serialVersionUID = 1L;
	
	private final Long buildId;
	
	public PullRequestBuildEvent(Build build) {
		super(null, new Date(), build.getRequest());
		buildId = build.getId();
	}

	@Override
	public boolean isMinor() {
		return true;
	}
	
	public Build getBuild() {
		return OneDev.getInstance(BuildService.class).load(buildId);
	}

	@Override
	public String getActivityTitle() {
		return "Build updated";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		var build = getBuild();
		var version = build.getVersion() != null ? " (" + build.getVersion() + ")" : "";
		return statement("Build #" + build.getNumber() + version + " is " + build.getStatus());
	}

}
