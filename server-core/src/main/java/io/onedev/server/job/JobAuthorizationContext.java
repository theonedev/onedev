package io.onedev.server.job;

import static io.onedev.server.web.translation.Translation._T;

import java.text.MessageFormat;
import java.util.Set;
import java.util.Stack;
import java.util.function.Predicate;

import org.apache.shiro.subject.Subject;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.OneDev;
import io.onedev.server.buildspecmodel.inputspec.SecretInput;
import io.onedev.server.job.match.JobMatch;
import io.onedev.server.job.match.JobMatchContext;
import io.onedev.server.model.Project;
import io.onedev.server.model.support.administration.GroovyScript;
import io.onedev.server.model.support.administration.jobexecutor.JobExecutor;
import io.onedev.server.model.support.build.JobSecret;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.AccessTokenService;
import io.onedev.server.util.HierarchicalContext;
import io.onedev.server.util.ProjectScopedBranch;

public class JobAuthorizationContext {
	
	private final Project project;
	
	@Nullable
	private final ObjectId commitId;
		
	@Nullable
	private final Set<ProjectScopedBranch> contributingBranches;
	
	private static final ThreadLocal<Stack<JobAuthorizationContext>> stack = ThreadLocal.withInitial(Stack::new);

	public JobAuthorizationContext(Project project, @Nullable ObjectId commitId) {
		this(project, commitId, null);
	}

	public JobAuthorizationContext(Project project, @Nullable ObjectId commitId,
								   @Nullable Set<ProjectScopedBranch> contributingBranches) {
		this.project = project;
		this.commitId = commitId;
		this.contributingBranches = contributingBranches != null ? Set.copyOf(contributingBranches) : null;
	}
	
	private boolean hasForkContribution() {
		return contributingBranches != null && contributingBranches.stream()
				.anyMatch(branch -> !branch.getProjectId().equals(project.getId()));
	}

	private boolean matches(Predicate<JobMatchContext> rule, @Nullable String jobName) {
		if (contributingBranches == null)
			return rule.test(new JobMatchContext(project, null, commitId, jobName));
		for (var branch : contributingBranches) {
			var branchProject = branch.getProjectId().equals(project.getId()) ? project : branch.getProject(false);
			if (branchProject == null
					|| !rule.test(new JobMatchContext(branchProject, branch.getBranchName(), null, jobName))) {
				return false;
			}
		}
		return true;
	}

	public boolean isExecutorAuthorized(JobExecutor executor, String jobName) {
		return matches(executor::isApplicable, jobName);
	}

	public boolean isScriptAuthorized(GroovyScript script) {
		var authorization = script.getJobAuthorization();
		return authorization == null || matches(JobMatch.parse(authorization, true, false)::matches, null);
	}

	public Subject getSubject(@Nullable String accessTokenSecret) {
		if (accessTokenSecret != null) {
			String secretValue = getSecretValue(accessTokenSecret);
			var accessToken = OneDev.getInstance(AccessTokenService.class).findByValue(secretValue);
			if (accessToken == null)
				throw new ExplicitException(_T("Invalid access token"));
			return accessToken.asSubject();
		} else {
			return SecurityUtils.asAnonymous();
		}
	}

	public String getSecretValue(String secretName) {
		if (secretName.startsWith(SecretInput.LITERAL_VALUE_PREFIX)) {
			return secretName.substring(SecretInput.LITERAL_VALUE_PREFIX.length());
		} else {
			for (JobSecret secret: project.getHierarchyJobSecrets()) {
				if (secret.getName().equals(secretName)) {
					String authorization = secret.getAuthorization();
					if (authorization == null) {
						return normalizeSecretValue(secret.getValue());
					} else {
						JobMatch jobMatch = JobMatch.parse(authorization, false, false);
						// With a contribution from a fork, check commit reachability in the build project.
						boolean authorized = hasForkContribution()
								? jobMatch.matches(new JobMatchContext(project, null, commitId, null))
								: matches(jobMatch::matches, null);
						if (authorized)
							return normalizeSecretValue(secret.getValue());
					}
				}
			}
			throw new ExplicitException(MessageFormat.format(
					_T("No authorized job secret found (project: {0}, job secret: {1})"),
					project.getPath(), secretName));
		}
	}
	
	private String normalizeSecretValue(String secretValue) {
		return secretValue.replace("\r\n", "\n");
	}

	public static void push(JobAuthorizationContext jobAuthorizationContext) {
		stack.get().push(jobAuthorizationContext);
	}

	public static void pop() {
		stack.get().pop();
	}

	@Nullable
	public static JobAuthorizationContext get() {
		if (!stack.get().isEmpty()) {
			return stack.get().peek();
		} else {
			var hierarchicalContext = HierarchicalContext.get();
			if (hierarchicalContext != null) {
				JobAuthorizationContextAware jobAuthorizationContextAware = hierarchicalContext.findData(
					JobAuthorizationContextAware.class);
				if (jobAuthorizationContextAware != null)
					return jobAuthorizationContextAware.getJobAuthorizationContext();
			}
			return null;
		}
	}

}
