package io.onedev.server.buildspec.step;

import java.io.File;
import java.io.Serial;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import io.onedev.server.model.support.build.JobSecret;
import jakarta.validation.constraints.NotNull;

import org.eclipse.jgit.lib.Repository;

import io.onedev.commons.codeassist.InputSuggestion;
import io.onedev.commons.utils.ExplicitException;
import io.onedev.commons.utils.StringUtils;
import io.onedev.commons.utils.TaskLogger;
import io.onedev.k8shelper.ServerStepResult;
import io.onedev.server.OneDev;
import io.onedev.server.annotation.ChoiceProvider;
import io.onedev.server.annotation.Editable;
import io.onedev.server.annotation.Interpolative;
import io.onedev.server.buildspec.BuildSpec;
import io.onedev.server.buildspec.step.branchnameprovider.BranchNameFromTriggeringIssue;
import io.onedev.server.buildspec.step.branchnameprovider.BranchNameProvider;
import io.onedev.server.git.GitUtils;
import io.onedev.server.git.service.GitService;
import io.onedev.server.git.service.RefFacade;
import io.onedev.server.model.Project;
import io.onedev.server.persistence.SessionService;
import io.onedev.server.service.BuildService;
import io.onedev.server.web.util.SuggestionUtils;

import static java.util.Objects.requireNonNull;

@Editable(name="Create Branch", order=280)
public class CreateBranchStep extends ServerSideStep {

	@Serial
	private static final long serialVersionUID = 1L;
	
	private BranchNameProvider branchNameProvider = new BranchNameFromTriggeringIssue();
	
	private String createFrom;
	
	private String accessTokenSecret;
	
	@Editable(order=1000, name="Branch Name")
	@NotNull
	public BranchNameProvider getBranchNameProvider() {
		return branchNameProvider;
	}

	public void setBranchNameProvider(BranchNameProvider branchNameProvider) {
		this.branchNameProvider = branchNameProvider;
	}

	@Editable(order=1100, placeholder = "Build Commit", description="Optionally specify revision " +
			"to create branch from. Leave empty to create from build commit")
	@Interpolative(variableSuggester="suggestVariables", literalSuggester="suggestRevisions")
	public String getCreateFrom() {
		return createFrom;
	}

	public void setCreateFrom(String createFrom) {
		this.createFrom = createFrom;
	}

	@SuppressWarnings("unused")
	private static List<InputSuggestion> suggestVariables(String matchWith) {
		return BuildSpec.suggestVariables(matchWith, true, true, false);
	}

	@SuppressWarnings("unused")
	private static List<InputSuggestion> suggestRevisions(String matchWith) {
		Project project = Project.get();
		if (project != null)
			return SuggestionUtils.suggestRevisions(project, matchWith);
		else
			return new ArrayList<>();
	}

	@Editable(order=1060, description="For build commit not reachable from default branch, " +
			"a <a href='${docsite}/tutorials/cicd/job-secrets' target='_blank'>job secret</a> should be specified as access token with create branch permission")
	@ChoiceProvider("getAccessTokenSecretChoices")
	public String getAccessTokenSecret() {
		return accessTokenSecret;
	}

	public void setAccessTokenSecret(String accessTokenSecret) {
		this.accessTokenSecret = accessTokenSecret;
	}

	@SuppressWarnings("unused")
	private static List<String> getAccessTokenSecretChoices() {
		return requireNonNull(Project.get()).getHierarchyJobSecrets()
				.stream().map(JobSecret::getName).collect(Collectors.toList());
	}

	@Override
	public ServerStepResult run(Long buildId, File inputDir, TaskLogger logger) {
		return OneDev.getInstance(SessionService.class).call(() -> {
			var build = OneDev.getInstance(BuildService.class).load(buildId);
			Project project = build.getProject();
			String branchName = branchNameProvider.getBranchName(build);

			if (StringUtils.isBlank(branchName))
				throw new ExplicitException("Branch name should not be empty");
			if (!Repository.isValidRefName(GitUtils.branch2ref(branchName)))
				throw new ExplicitException("Invalid branch name: " + branchName);

			if (build.canCreateBranch(getAccessTokenSecret(), branchName)) {
				RefFacade branchRef = project.getBranchRef(branchName);
				if (branchRef != null) {
					logger.warning("Branch '" + branchName + "' already exists");
				} else {
					String revision = getCreateFrom();
					if (revision == null)
						revision = build.getCommitHash();
					OneDev.getInstance(GitService.class).createBranch(project, branchName, revision);
				}
			} else {
				logger.error("This build is not authorized to create branch '" + branchName + "'");
				return new ServerStepResult(false);
			}
			return new ServerStepResult(true);
		});
	}

}
