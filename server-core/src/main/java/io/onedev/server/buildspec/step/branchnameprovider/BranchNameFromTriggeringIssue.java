package io.onedev.server.buildspec.step.branchnameprovider;

import java.io.Serial;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.OneDev;
import io.onedev.server.annotation.Editable;
import io.onedev.server.model.Build;
import io.onedev.server.service.IssueService;

@Editable(order=100, name="Generate from triggering issue", description="""
		Generate a branch name from the issue that triggered the build. If a Lite Model is configured
		under <i>Administration / AI Settings</i>, it will generate a concise English suffix.
		Otherwise, the issue title will be normalized directly.""")
public class BranchNameFromTriggeringIssue implements BranchNameProvider {

	@Serial
	private static final long serialVersionUID = 1L;

	@Override
	public String getBranchName(Build build) {
		if (build.getIssue() != null) {
			return OneDev.getInstance(IssueService.class).suggestBranch(build.getIssue());
		} else {
			throw new ExplicitException("Generating a branch name from the triggering issue requires an 'Issue in state' trigger");
		}
	}

}
