package io.onedev.server.job;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import io.onedev.commons.utils.TaskLogger;
import io.onedev.k8shelper.ServerStepResult;
import io.onedev.server.model.Build;
import io.onedev.server.model.Issue;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.terminal.Shell;
import io.onedev.server.util.ProjectScopedBranch;

public interface JobService {
	
	default Build submit(User user, Project project, ObjectId commitId, String jobName,
						 Map<String, List<String>> paramMap, String refName,
						 @Nullable PullRequest request, @Nullable Issue issue, String reason) {
		var contributingBranches = request != null ? request.getContributingBranchesForCommit(commitId) : null;
		return submit(user, project, commitId, jobName, paramMap, refName, request, contributingBranches, issue, reason);
	}

	/**
	 * Submit with the contributing branches captured by the event or parent build.
	 * A discard records only the target branch. A merge preview records the source
	 * branch and all contributing target branches.
	 */
	Build submit(User user, Project project, ObjectId commitId, String jobName,
				 Map<String, List<String>> paramMap, String refName, @Nullable PullRequest request,
				 @Nullable Set<ProjectScopedBranch> commitContributingBranches, @Nullable Issue issue, String reason);

	void resubmit(User user, Build build, String reason);
	
	void cancel(Build build);
	
	void resume(Build build);

	boolean runJob(JobContext jobContext, JobRunnable runnable);

	void notifyJobRunning(Long buildId, @Nullable Long agentId);
	
	JobShell openShell(Build build, JobTerminal terminal);
	
	JobContext getJobContext(String jobToken, boolean mustExist);
	
	@Nullable
	Shell getShell(String sessionId);
	
	void reportJobWorkDir(JobContext jobContext, String workDirPath);
	
	@Nullable
	JobContext getJobContext(Long buildId);

	void copyDependencies(JobContext jobContext, File targetDir);
	
	ServerStepResult runServerStep(JobContext jobContext, List<Integer> stepPosition, File inputDir,
								   Map<String, String> placeholderValues, boolean callByAgent,
								   TaskLogger logger);
	
}
