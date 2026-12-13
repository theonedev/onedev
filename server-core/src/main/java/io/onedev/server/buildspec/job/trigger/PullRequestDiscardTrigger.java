package io.onedev.server.buildspec.job.trigger;

import java.io.Serial;

import com.google.common.collect.Iterables;

import io.onedev.server.annotation.Editable;
import io.onedev.server.buildspec.job.Job;
import io.onedev.server.buildspec.job.TriggerMatch;
import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.event.project.pullrequest.PullRequestChanged;
import io.onedev.server.git.GitUtils;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestDiscardData;

@Editable(order=320, name="Pull request discard", description="Job will run on head commit of target branch")
public class PullRequestDiscardTrigger extends PullRequestTrigger {

	@Serial
	private static final long serialVersionUID = 1L;

	@Override
	protected TriggerMatch triggerMatches(ProjectEvent event, Job job) {
		if (event instanceof PullRequestChanged changed && changed.getChange().getData() instanceof PullRequestDiscardData) {
			var targetBranch = Iterables.getOnlyElement(changed.getContributingBranches()).getBranchName();
			return triggerMatches(changed.getRequest(), GitUtils.branch2ref(targetBranch), "Pull request is discarded");
		}
		return null;
	}

	@Override
	public String getTriggerDescription() {
		return getTriggerDescription("discard");
	}

}
