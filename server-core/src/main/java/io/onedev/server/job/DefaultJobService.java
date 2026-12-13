package io.onedev.server.job;

import com.google.common.base.Throwables;
import com.google.common.collect.Lists;
import com.hazelcast.map.IMap;
import io.onedev.agent.job.JobUtils;
import io.onedev.commons.loader.ManagedSerializedForm;
import io.onedev.commons.utils.*;
import io.onedev.k8shelper.*;
import io.onedev.server.OneDev;
import io.onedev.server.annotation.Interpolative;
import io.onedev.server.annotation.Path;
import io.onedev.server.buildspec.BuildSpec;
import io.onedev.server.buildspec.BuildSpecParseException;
import io.onedev.server.buildspec.Service;
import io.onedev.server.buildspec.job.Job;
import io.onedev.server.buildspec.job.JobDependency;
import io.onedev.server.buildspec.job.JobExecutorDiscoverer;
import io.onedev.server.buildspec.job.TriggerMatch;
import io.onedev.server.buildspec.job.action.PostBuildAction;
import io.onedev.server.buildspec.job.action.condition.ActionCondition;
import io.onedev.server.buildspec.job.projectdependency.ProjectDependency;
import io.onedev.server.buildspec.job.retrycondition.RetryCondition;
import io.onedev.server.buildspec.job.retrycondition.RetryContext;
import io.onedev.server.buildspec.job.trigger.ScheduleTrigger;
import io.onedev.server.buildspec.param.ParamUtils;
import io.onedev.server.buildspec.param.spec.ParamSpec;
import io.onedev.server.buildspec.param.spec.SecretParam;
import io.onedev.server.buildspec.step.ServerSideStep;
import io.onedev.server.buildspec.step.Step;
import io.onedev.server.cluster.ClusterService;
import io.onedev.server.cluster.ClusterTask;
import io.onedev.server.event.Listen;
import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.event.project.ProjectDeleted;
import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.event.project.RefUpdated;
import io.onedev.server.event.project.ScheduledTimeReaches;
import io.onedev.server.event.project.build.*;
import io.onedev.server.event.project.pullrequest.PullRequestEvent;
import io.onedev.server.event.system.SystemStarted;
import io.onedev.server.event.system.SystemStarting;
import io.onedev.server.event.system.SystemStopping;
import io.onedev.server.exception.BadRequestException;
import io.onedev.server.exception.ServerNotFoundException;
import io.onedev.server.git.GitUtils;
import io.onedev.server.git.service.GitService;
import io.onedev.server.logging.ServerLogger;
import io.onedev.server.logging.build.BuildLogService;
import io.onedev.server.model.*;
import io.onedev.server.model.Build.Status;
import io.onedev.server.model.support.administration.DockerAware;
import io.onedev.server.model.support.administration.jobexecutor.JobExecutor;
import io.onedev.server.model.support.administration.jobexecutor.SandboxAware;
import io.onedev.server.model.support.build.StepExecution;
import io.onedev.server.persistence.SessionService;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.persistence.annotation.Transactional;
import io.onedev.server.persistence.dao.Dao;
import io.onedev.server.security.CodePullAuthorizationSource;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.security.permission.AccessProject;
import io.onedev.server.security.permission.ProjectPermission;
import io.onedev.server.service.*;
import io.onedev.server.taskschedule.SchedulableTask;
import io.onedev.server.taskschedule.TaskScheduler;
import io.onedev.server.terminal.Shell;
import io.onedev.server.util.ContributingBranchesAware;
import io.onedev.server.util.ProjectScopedBranch;
import io.onedev.server.util.ProjectScopedCommit;
import io.onedev.server.util.ProjectScopedCommitAware;
import io.onedev.server.util.concurrent.WorkExecutionService;
import io.onedev.server.util.interpolative.JobVariableInterpolator;
import io.onedev.server.util.patternset.PatternSet;
import io.onedev.server.validation.validator.PathValidator;
import io.onedev.server.web.editable.EditableStringTransformer;
import io.onedev.server.web.editable.EditableUtils;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ValidationException;
import jakarta.validation.Validator;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.Invocation;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import nl.altindag.ssl.SSLFactory;
import org.apache.shiro.subject.Subject;
import org.eclipse.jgit.lib.ObjectId;
import org.joda.time.DateTime;
import org.jspecify.annotations.Nullable;
import org.quartz.CronExpression;
import org.quartz.ScheduleBuilder;
import org.quartz.SimpleScheduleBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;
import static io.onedev.commons.utils.ExceptionUtils.find;
import static io.onedev.k8shelper.KubernetesHelper.replacePlaceholders;
import static io.onedev.server.buildspec.param.ParamUtils.resolveParams;
import static java.util.Objects.requireNonNull;
import static org.eclipse.jgit.lib.Constants.R_HEADS;

@Singleton
public class DefaultJobService implements JobService, Runnable, CodePullAuthorizationSource, Serializable {

	private static final int SEQUENTIAL_LOCK_LEASE_SECONDS = 60;

	private static final int CHECK_INTERVAL = 5; 

	private static final int CACHE_SCHEDULE_PRIORITY = 10;
	
	private static final String TIMEOUT_MESSAGE = "Job execution timed out";

	private static final Logger logger = LoggerFactory.getLogger(DefaultJobService.class);

	private final Map<Long, Future<Boolean>> jobFutures = new ConcurrentHashMap<>();

	private final Map<String, Collection<Thread>> serverStepThreads = new ConcurrentHashMap<>();

	private final Map<String, List<Action>> jobActions = new ConcurrentHashMap<>();

	private final Map<String, JobRunnable> jobRunnables = new ConcurrentHashMap<>();
	
	private final Map<String, Shell> jobShells = new ConcurrentHashMap<>();

	@Inject
	private Dao dao;

	@Inject
	private ProjectService projectService;

	@Inject
	private BuildService buildService;

	@Inject
	private PullRequestService pullRequestService;

	@Inject
	private IssueService issueService;

	@Inject
	private ListenerRegistry listenerRegistry;

	@Inject
	private TransactionService transactionService;

	@Inject
	private SessionService sessionService;

	@Inject
	private BuildLogService buildLogService;

	@Inject
	private UserService userService;

	@Inject
	private AccessTokenService accessTokenService;

	@Inject
	private SettingService settingService;

	@Inject
	private ExecutorService executorService;

	@Inject
	private TaskScheduler taskScheduler;

	@Inject
	private Validator validator;

	@Inject
	private ClusterService clusterService;

	@Inject
	private GitService gitService;

	@Inject
	private SSLFactory sslFactory;

	@Inject
	private WorkExecutionService workExecutionService;

	@Inject
	private JobTerminalService jobTerminalService;

	private volatile Thread thread;

	private final Semaphore checkSignal = new Semaphore(0);

	private final Map<String, JobContext> jobContexts = new ConcurrentHashMap<>();

	private volatile IMap<String, String> jobServers;

	private final Map<String, AtomicReference<Date>> jobRunningDates = new ConcurrentHashMap<>();
	
	private volatile IMap<String, Date> sequentialKeys;

	private volatile Map<String, List<JobSchedule>> branchSchedules;
	
	private volatile String maintenanceTaskId;
	
	private volatile String branchSchedulesTaskId;

	@Serial
    public Object writeReplace() throws ObjectStreamException {
		return new ManagedSerializedForm(JobService.class);
	}

	private void validateBuildSpec(Project project, ObjectId commitId, BuildSpec buildSpec) {
		Project.push(project);
		try {
			for (ConstraintViolation<?> violation : validator.validate(buildSpec)) {
				String message = String.format("Error validating build spec (project: %s, commit: %s, location: %s, message: %s)",
						project.getPath(), commitId.name(), violation.getPropertyPath(), violation.getMessage());
				throw new ValidationException(message);
			}
		} finally {
			Project.pop();
		}
	}

	@Transactional
	@Override
	public Build submit(User user, Project project, ObjectId commitId, String jobName,
						Map<String, List<String>> paramMap, String refName,
						@Nullable PullRequest request, @Nullable Set<ProjectScopedBranch> commitContributingBranches,
						@Nullable Issue issue, String reason) {
		if (request != null) {
			checkArgument(project.equals(request.getTargetProject()), "Pull request builds must run in the target project");
			checkArgument(commitContributingBranches != null && !commitContributingBranches.isEmpty(),
					"Pull request builds require recorded contributing branches");
		}
		commitContributingBranches = commitContributingBranches != null ? Set.copyOf(commitContributingBranches) : null;
		JobAuthorizationContext.push(new JobAuthorizationContext(project, commitId, commitContributingBranches));
		try {
			// Lock to guarantee uniqueness of build (by project, commit, job and parameters)
			Lock lock = LockUtils.getLock("job-servie: " + project.getId() + "-" + commitId.name());
			lock.lockInterruptibly();
			transactionService.mustRunAfterTransaction(lock::unlock);

			BuildSpec buildSpec = project.getBuildSpec(commitId);
			if (buildSpec == null) {
				throw new ExplicitException(String.format(
						"Build spec not defined (project: %s, commit: %s)",
						project.getPath(), commitId.name()));
			}

			validateBuildSpec(project, commitId, buildSpec);

			if (!buildSpec.getJobMap().containsKey(jobName)) {
				var errorMessage = String.format(
						"Job not found (project: %s, commit: %s, job: %s)",
						project.getPath(), commitId.name(), jobName);
				throw new BadRequestException(errorMessage);
			}

			return doSubmit(user, project, commitId, jobName, paramMap, refName, request, commitContributingBranches, issue, reason);
		} catch (Throwable t) {
			throw ExceptionUtils.unchecked(t);
		} finally {
			JobAuthorizationContext.pop();
		}
	}

	private Build doSubmit(User user, Project project, ObjectId commitId, String jobName,
						   Map<String, List<String>> paramMap, String refName, 
						   @Nullable PullRequest request, @Nullable Set<ProjectScopedBranch> contributingBranches,
						   @Nullable Issue issue, String reason) {
		Build build = new Build();
		build.setProject(project);
		build.setCommitHash(commitId.name());
		build.setJobName(jobName);
		build.setToken(UUID.randomUUID().toString());
		build.setSubmitDate(new Date());
		build.setStatus(Build.Status.WAITING);
		build.setSubmitReason(reason);
		build.setSubmitter(user);
		build.setRefName(refName);
		build.setRequest(request);
		build.setContributingBranches(contributingBranches);
		build.setIssue(issue);

		ProjectScopedCommit.push(new ProjectScopedCommit(project, commitId));
		try {
			ParamUtils.validateParamMap(requireNonNull(build.getJob()).getParamSpecs(), paramMap);
		} finally {
			ProjectScopedCommit.pop();
		}

		Map<String, List<String>> paramMapToQuery = new HashMap<>(paramMap);
		for (ParamSpec paramSpec : build.getJob().getParamSpecs()) {
			if (paramSpec instanceof SecretParam)
				paramMapToQuery.remove(paramSpec.getName());
		}

		Collection<Build> builds = buildService.query(project, commitId, jobName,
				refName, Optional.ofNullable(request), Optional.ofNullable(issue), 
				paramMapToQuery).stream()
				.filter(it -> Objects.equals(it.getContributingBranches(), contributingBranches))
				.toList();

		if (builds.isEmpty()) {
			for (Map.Entry<String, List<String>> entry : paramMap.entrySet()) {
				ParamSpec paramSpec = checkNotNull(build.getJob().getParamSpecMap().get(entry.getKey()));
				if (!entry.getValue().isEmpty()) {
					for (String string : entry.getValue()) {
						BuildParam param = new BuildParam();
						param.setBuild(build);
						param.setName(entry.getKey());
						param.setType(paramSpec.getType());
						param.setValue(string);
						build.getParams().add(param);
					}
				} else {
					BuildParam param = new BuildParam();
					param.setBuild(build);
					param.setName(entry.getKey());
					param.setType(paramSpec.getType());
					build.getParams().add(param);
				}
			}

			JobVariableInterpolator interpolator = new JobVariableInterpolator(build, build.getParamCombination());
			for (JobDependency dependency : build.getJob().getJobDependencies()) {
				JobDependency interpolated = interpolator.interpolateProperties(dependency);
				List<Map<String, List<String>>> dependencyParamMaps;
				ProjectScopedCommit.push(new ProjectScopedCommit(project, commitId));
				try {
					dependencyParamMaps = resolveParams(build, build.getParamCombination(), 
							interpolated.getParamMatrix(), interpolated.getExcludeParamMaps());
				} finally {
					ProjectScopedCommit.pop();
				}
				for (var dependencyParamMap: dependencyParamMaps) {
					Build dependencyBuild = doSubmit(user, project, commitId, interpolated.getJobName(), 
							dependencyParamMap, refName, request, contributingBranches, issue, reason);
					BuildDependence dependence = new BuildDependence();
					dependence.setDependency(dependencyBuild);
					dependence.setDependent(build);
					dependence.setRequireSuccessful(interpolated.isRequireSuccessful());
					dependence.setArtifacts(interpolated.getArtifacts());
					dependence.setDestinationPath(interpolated.getDestinationPath());
					build.getDependencies().add(dependence);
				}
			}
			for (ProjectDependency dependency : build.getJob().getProjectDependencies()) {
				dependency = interpolator.interpolateProperties(dependency);
				Project dependencyProject = projectService.findByPath(dependency.getProjectPath());
				if (dependencyProject == null)
					throw new ExplicitException("Unable to find dependency project: " + dependency.getProjectPath());

				Subject subject;
				if (dependency.getAccessTokenSecret() != null) {
					String secretValue = build.getJobAuthorizationContext().getSecretValue(dependency.getAccessTokenSecret());
					var accessToken = accessTokenService.findByValue(secretValue);
					if (accessToken == null) {
						throw new ExplicitException("Unable to access dependency project '"
								+ dependency.getProjectPath() + "': invalid access token");
					}
					subject = accessToken.asSubject();
				} else {
					subject = SecurityUtils.asAnonymous();
				}

				Build dependencyBuild = dependency.getBuildProvider().getBuild(dependencyProject);
				if (dependencyBuild == null) {
					String errorMessage = "Unable to find dependency build in project '%s'".formatted(dependencyProject.getPath());
					throw new ExplicitException(errorMessage);
				}

				AccessProject projectPermission = new AccessProject();
				if (!dependencyProject.isPermittedByLoginUser(projectPermission)
						&& !subject.isPermitted(new ProjectPermission(dependencyProject, projectPermission))) {
					throw new ExplicitException("Unable to access dependency build '"
							+ dependencyBuild.getReference().toString(null) + "': permission denied");
				}
				
				if (build.getDependencies().stream()
						.anyMatch(it -> it.getDependency().equals(dependencyBuild))) {
					throw new ExplicitException("Duplicate dependency build '"
							+ dependencyBuild.getReference().toString(null) + "'");
				}

				BuildDependence dependence = new BuildDependence();
				dependence.setDependency(dependencyBuild);
				dependence.setDependent(build);
				dependence.setRequireSuccessful(dependency.isRequireSuccessful());
				dependence.setArtifacts(dependency.getArtifacts());
				dependence.setDestinationPath(dependency.getDestinationPath());
				build.getDependencies().add(dependence);
			}

			buildService.create(build);
			buildSubmitted(build);

			Long buildId = build.getId();
			Long projectId = project.getId();
			Long requestId = PullRequest.idOf(request);
			Long issueId = Issue.idOf(issue);
			sessionService.runAsyncAfterCommit(() -> {
				SecurityUtils.bindAsSystem();
				Project innerProject = projectService.load(projectId);
				PullRequest innerRequest;
				if (requestId != null)
					innerRequest = pullRequestService.load(requestId);
				else
					innerRequest = null;
				Issue innerIssue;
				if (issueId != null)
					innerIssue = issueService.load(issueId);
				else 
					innerIssue = null;
				for (Build unfinished : buildService.queryUnfinished(innerProject, jobName, refName,
						Optional.ofNullable(innerRequest), Optional.ofNullable(innerIssue), paramMapToQuery)) {
					if (unfinished.getId() < buildId
							&& (innerRequest != null || gitService.isMergedInto(innerProject, null, unfinished.getCommitId(), commitId))) {
						cancel(unfinished);
					}
				}
			});

			return build;
		} else {
			return builds.iterator().next();
		}
	}

	private void buildSubmitted(Build build) {
		Long projectId = build.getProject().getId();
		Long buildNumber = build.getNumber();
		projectService.runOnActiveServer(projectId, () -> {
			FileUtils.cleanDir(buildService.getBuildDir(projectId, buildNumber));
			return null;
		});
		listenerRegistry.post(new BuildSubmitted(build));
	}

	private boolean isApplicable(Build build, JobExecutor executor) {
		var job = requireNonNull(build.getJob());
		if (job.isExecuteInSandbox() != (executor instanceof SandboxAware))
			return false;
		if (!job.getRequiredServices().isEmpty()
				&& !(executor instanceof DockerAware) && !(executor instanceof SandboxAware))
			return false;
			
		for (var step: job.getSteps()) {
			if (!step.isApplicable(build, executor)) 
				return false;
		}
		return build.getJobAuthorizationContext().isExecutorAuthorized(executor, build.getJobName());
	}

	private JobExecutor getJobExecutor(Build build, @Nullable String jobExecutorName, TaskLogger jobLogger) {
		if (jobExecutorName != null) {
			var jobExecutor = settingService.getJobExecutors().stream()
				.filter(it -> it.getName().equals(jobExecutorName))
				.findFirst()
				.orElseThrow(() -> new ExplicitException("Unable to find specified job executor '" + jobExecutorName + "'"));
			if (!jobExecutor.isEnabled())
				throw new ExplicitException("Specified job executor '" + jobExecutorName + "' is disabled");
			else if (!isApplicable(build, jobExecutor))
				throw new ExplicitException("Specified job executor '" + jobExecutorName + "' is not applicable for current job");
			else 
				return jobExecutor;
		} else {
			if (!settingService.getJobExecutors().isEmpty()) {
				return settingService.getJobExecutors().stream()
					.filter(it -> it.isEnabled() && isApplicable(build, it))
					.findFirst()
					.orElseThrow(() -> new ExplicitException("No applicable job executor"));
			} else {
				jobLogger.log("No job executor defined, auto-discovering...");
				List<JobExecutorDiscoverer> discoverers = new ArrayList<>(OneDev.getExtensions(JobExecutorDiscoverer.class));
				discoverers.sort(Comparator.comparing(JobExecutorDiscoverer::getOrder));
				for (var discoverer : discoverers) {
					JobExecutor jobExecutor = discoverer.discover();
					if (jobExecutor != null) {
						jobExecutor.setName("auto-discovered");
						if (isApplicable(build, jobExecutor)) {
							jobLogger.log("Discovered " + EditableUtils.getDisplayName(jobExecutor.getClass()).toLowerCase());
							return jobExecutor;
						}
					}
				}
				throw new ExplicitException("No applicable executor discovered for current job");
			}
		}
	}

	private void resetLog(Build build) {
		buildLogService.clear(build.getLogContext());
		resetStepExecutions(build);
	}

	private void resetStepExecutions(Build build) {
		build.getStepExecutions().clear();
		build.setFinalization(false);
	}

	private Future<Boolean> execute(Build build) {		
		// Recovery after a server restart can reuse a build with already-flushed stage logs.
		resetLog(build);
		String jobToken = build.getToken();
		JobVariableInterpolator interpolator = new JobVariableInterpolator(build, build.getParamCombination());

		TaskLogger jobLogger = buildLogService.newLogger(build);
		Long projectId = build.getProject().getId();
		String projectPath = build.getProject().getPath();
		String projectGitDir = projectService.getGitDir(build.getProject().getId()).getAbsolutePath();
		Long buildId = build.getId();
		Long buildNumber = build.getNumber();
		Long buildSequence = build.getSubmitSequence();
		String refName = build.getRefName();
		ObjectId commitId = ObjectId.fromString(build.getCommitHash());
		BuildSpec buildSpec = requireNonNull(build.getSpec());

		List<ServiceFacade> services = new ArrayList<>();
		List<Action> actions = new ArrayList<>();
		long timeout;

		Job job;
		JobExecutor jobExecutor;
		String sandboxTemplate;
		String sequentialKey;
		JobAuthorizationContext.push(build.getJobAuthorizationContext());
		Build.push(build);
		try {
			job = requireNonNull(build.getJob());
			String jobExecutorName = interpolator.interpolate(job.getJobExecutor());
			jobExecutor = interpolator.interpolateProperties(getJobExecutor(build, jobExecutorName, jobLogger));
			sandboxTemplate = job.isExecuteInSandbox() ? interpolator.interpolate(job.getSandboxTemplate()) : null;
			String sequentialGroup = interpolator.interpolate(job.getSequentialGroup());
			if (sequentialGroup != null)
				sequentialKey = jobExecutorName + ":" + sequentialGroup;
			else
				sequentialKey = null;

			for (Step step : job.getSteps()) {
				step = interpolator.interpolateProperties(step);
				actions.add(step.getAction(build, jobExecutor, jobToken, build.getParamCombination()));
			}

			for (String serviceName : job.getRequiredServices()) {
				Service service = buildSpec.getServiceMap().get(serviceName);
				services.add(interpolator.interpolateProperties(service).getFacade(build, jobToken));
			}
			
			timeout = job.getTimeout() * 1000L;
		} finally {
			Build.pop();
			JobAuthorizationContext.pop();
		}

		JobContext jobContext = new JobContext(jobToken, jobExecutor, sandboxTemplate, projectId, projectPath,
				projectGitDir, buildId, buildNumber, buildSequence, actions, refName, commitId,
				services, timeout, build.getSecretMasker());
		
		return executorService.submit(() -> {
			int retried = 0;
			while (true) {
				jobLogger.log(JobUtils.buildPhaseMessage(JobHelper.INITIALIZATION));
				if (retried > 0)
					jobLogger.notice(String.format("Retrying job (attempt %d of %d)...", retried + 1, job.getMaxAttempts()));
				if (sequentialKey != null) {
					jobLogger.log("Locking sequential group...");
					while (true) {
						if (sequentialKeys.putIfAbsent(sequentialKey, new Date(), SEQUENTIAL_LOCK_LEASE_SECONDS, TimeUnit.SECONDS) != null)
							Thread.sleep(1000);
						else
							break;
					}
				}
				// Store original job actions as the copy in job context will be fetched from cluster and 
				// some transient fields (such as step object in ServerSideFacade) will not be preserved 
				jobActions.put(jobToken, actions);
				buildLogService.addLogger(jobToken, jobLogger);
				serverStepThreads.put(jobToken, new ArrayList<>());
				Throwable throwable = null;
				try {
					var runningDateRef = new AtomicReference<Date>();
					jobRunningDates.put(jobToken, runningDateRef);
					var future = executorService.submit(() -> jobExecutor.execute(jobContext, jobLogger));
					try {
						Date runningDate = null;
						while (true) {
							if (runningDate == null)
								runningDate = runningDateRef.get();
							// Renew independently of job timeout, including while the job is pending.
							if (sequentialKey != null)
								sequentialKeys.setTtl(sequentialKey, SEQUENTIAL_LOCK_LEASE_SECONDS, TimeUnit.SECONDS);
							long waitTime = 1000;
							if (runningDate != null) {
								var remainingTime = timeout - (System.currentTimeMillis() - runningDate.getTime());
								if (remainingTime <= 0)
									throw new TimeoutException();
								waitTime = sequentialKey != null ? Math.min(waitTime, remainingTime) : remainingTime;
							}
							try {
								if (future.get(waitTime, TimeUnit.MILLISECONDS))
									return true;
								break;
							} catch (TimeoutException ignored) {
								// Recheck the running deadline and renew the sequential lock lease.
							}
						}
					} catch (Throwable t) {
						if (!future.isDone())
							future.cancel(true);
						if (t instanceof InterruptedException)
							throw t;
						else
							throwable = t;
					}
					
				} finally {
					jobRunningDates.remove(jobToken);
					Collection<Thread> threads = serverStepThreads.remove(jobToken);
					synchronized (threads) {
						for (Thread thread : threads)
							thread.interrupt();
					}
					buildLogService.removeLogger(jobToken);
					jobActions.remove(jobToken);
					
					if (sequentialKey != null)
						sequentialKeys.remove(sequentialKey);

					jobTerminalService.terminateShells(buildId);
				}
				if (!checkRetry(job, jobContext, jobLogger, throwable, retried)) {
					if (throwable != null)
						throw ExceptionUtils.unchecked(throwable);
					else
						return false;
				} else {
					retried++;
				}
			}
		});
	}
	
	private boolean checkRetry(Job job, JobContext jobContext, TaskLogger jobLogger,
							   @Nullable Throwable throwable, int retried) {
		if (retried + 1 < job.getMaxAttempts() && sessionService.call(() -> {
			RetryCondition retryCondition = RetryCondition.parse(job, job.getRetryCondition());
			AtomicReference<String> errorMessage = new AtomicReference<>(null);
			if (throwable != null) {
				log(throwable, new TaskLogger() {

					@Override
					public void log(String message, String sessionId) {
						errorMessage.set(message);
					}

				});
			}
			return retryCondition.matches(new RetryContext(buildService.load(jobContext.getBuildId()),
					errorMessage.get(), throwable != null && find(throwable, TimeoutException.class) != null));
		})) {
			if (throwable != null)
				log(throwable, jobLogger);
			jobLogger.warning("Job will be retried after a while...");
			try {
				Thread.sleep(job.getRetryDelay() * (long) (Math.pow(2, retried)) * 1000L);
			} catch (InterruptedException e2) {
				throw new RuntimeException(e2);
			}
			transactionService.run(() -> {
				Build innerBuild = buildService.load(jobContext.getBuildId());
				buildLogService.clear(innerBuild.getLogContext());
				innerBuild.setRunningDate(null);
				innerBuild.setPendingDate(new Date());
				innerBuild.setRetryDate(new Date());
				innerBuild.setStatus(Status.PENDING);
				innerBuild.getCheckoutPaths().clear();
				listenerRegistry.post(new BuildPending(innerBuild));
				buildService.update(innerBuild);
			});
			return true;
		} else {
			return false;
		}
	}

	private void log(Throwable e, TaskLogger logger) {
		if (find(e, TimeoutException.class) != null) {
			logger.error(TIMEOUT_MESSAGE);
		} else {
			var explicitException = find(e, ExplicitException.class);
			if (explicitException != null)
				logger.error(explicitException.getMessage());
			else
				logger.error("Error executing job", e);
		}
	}

	@Override
	public JobContext getJobContext(String jobToken, boolean mustExist) {
		var jobServer = jobServers.get(jobToken);
		if (mustExist && jobServer == null)
			throw new ExplicitException("No job context found for specified job token");
		if (jobServer != null) {
			var jobContext = clusterService.runOnServer(jobServer, () -> jobContexts.get(jobToken));
			if (mustExist && jobContext == null)
				throw new ExplicitException("No job context found for specified job token");
			return jobContext;
		} else {
			return null;
		}
	}

	private void markBuildError(Build build, String errorMessage) {
		build.setStatus(Build.Status.FAILED);
		buildLogService.newLogger(build).error(errorMessage);
		build.setFinishDate(new Date());
		buildService.update(build);
		listenerRegistry.post(new BuildFinished(build));
	}

	@Listen
	public void on(ProjectDeleted event) {
		var keysToRemove = new HashSet<String>();
		for (var key: branchSchedules.keySet()) {
			if (key.startsWith(event.getProjectId() + ":"))
				keysToRemove.add(key);
		}
		for (var key: keysToRemove)
			branchSchedules.remove(key);
	}
	
	@Sessional
	@Listen
	public void on(ProjectEvent event) {
		var commit = event instanceof ProjectScopedCommitAware aware ? aware.getProjectScopedCommit() : null;
		if (commit != null) {
			ObjectId commitId = commit.getCommitId();
			if (!commitId.equals(ObjectId.zeroId())) {
				var contributingBranches = event instanceof ContributingBranchesAware aware
						? aware.getContributingBranches() : null;
				if (event instanceof PullRequestEvent)
					requireNonNull(contributingBranches);
				JobAuthorizationContext.push(new JobAuthorizationContext(event.getProject(), commitId, contributingBranches));
				try {
					BuildSpec buildSpec = event.getProject().getBuildSpec(commitId);
					if (buildSpec != null) {
						validateBuildSpec(event.getProject(), commitId, buildSpec);
						for (Job job : buildSpec.getJobMap().values()) {
							TriggerMatch match = job.getTriggerMatch(event);
							if (match != null) {
								List<Map<String, List<String>>> paramMaps;
								ProjectScopedCommit.push(new ProjectScopedCommit(event.getProject(), commitId));
								try {
									paramMaps = resolveParams(null, null, 
											match.getParamMatrix(), match.getExcludeParamMaps());
								} finally {
									ProjectScopedCommit.pop();
								}
								Long projectId = event.getProject().getId();

								// run asynchrously as session may get closed due to exception
								sessionService.runAsyncAfterCommit(() -> {
                                    SecurityUtils.bindAsSystem();
                                    var user = SecurityUtils.getUser();
                                    Project project = projectService.load(projectId);
                                    try {
                                        for (var paramMap: paramMaps) {
                                            submit(user, project, commitId, job.getName(), paramMap, match.getRefName(),
                                                    match.getRequest(), contributingBranches, match.getIssue(), match.getReason());
                                        }
                                    } catch (Throwable e) {
                                        String message = String.format("Error submitting build (project: %s, commit: %s, job: %s)",
                                                project.getPath(), commitId.name(), job.getName());
                                        logException(message, e);
                                    }
                                });
							}
						}
					}
				} catch (Throwable t) {
					String message = String.format("Error checking job triggers (project: %s, commit: %s)",
							event.getProject().getPath(), commitId.name());
					logException(message, t);
				} finally {
					JobAuthorizationContext.pop();
				}
			}
		}
	}

	@Transactional
	@Override
	public void resubmit(User user, Build build, String reason) {
		resubmit(user, build, reason, new HashSet<>());
	}

	private void resubmit(User user, Build build, String reason, Collection<Long> resubmitBuildIds) {
		if (!resubmitBuildIds.add(build.getId()))
			return;
		if (!doResubmit(user, build, reason))
			return;

		var job = requireNonNull(build.getJob());
		var systemUser = userService.getSystem();
		if (job.isIncludeUpstreamWhenRebuild()) {
			for (var dependence : build.getDependencies()) {
				resubmit(systemUser, dependence.getDependency(),
						"Resubmitted by dependent build", resubmitBuildIds);
			}
		} else {
			resubmitRequiredDependencyBuilds(build, resubmitBuildIds);
		}
		if (job.isIncludeDownstreamWhenRebuild()) {
			for (var dependence : build.getDependents()) {
				resubmit(systemUser, dependence.getDependent(),
						"Resubmitted by dependency build", resubmitBuildIds);
			}
		}
	}

	private boolean doResubmit(User user, Build build, String reason) {
		if (build.isFinished()) {
			JobAuthorizationContext.push(build.getJobAuthorizationContext());
			try {
				BuildSpec buildSpec = build.getSpec();

				if (buildSpec == null) {
					throw new ExplicitException(String.format(
							"Build spec not defined (project: %s, commit: %s)",
							build.getProject().getPath(), build.getCommitHash()));
				}

				validateBuildSpec(build.getProject(), build.getCommitId(), buildSpec);

				if (!buildSpec.getJobMap().containsKey(build.getJobName())) {
					var errorMessage = String.format(
							"Job not found (project: %s, commit: %s, job: %s)",
							build.getProject().getPath(), build.getCommitId().name(), build.getJobName());
					throw new BadRequestException(errorMessage);
				}

				build.setStatus(Build.Status.WAITING);
				build.setSubmitSequence(build.getSubmitSequence()+1);
				build.setToken(UUID.randomUUID().toString());
				build.setFinishDate(null);
				build.setPendingDate(null);
				build.setRetryDate(null);
				build.setRunningDate(null);
				build.setSubmitDate(new Date());
				build.setSubmitter(user);
				build.setSubmitReason(reason);
				build.setCanceller(null);
				build.setAgent(null);
				build.getCheckoutPaths().clear();
				resetStepExecutions(build);

				buildService.update(build);
				buildSubmitted(build);
			} catch (ValidationException e) {
				throw new BadRequestException(e.getMessage());
			} finally {
				JobAuthorizationContext.pop();
			}
			return true;
		}
		return false;
	}

	private void resubmitRequiredDependencyBuilds(Build build, Collection<Long> resubmitBuildIds) {
		var systemUser = userService.getSystem();
		for (var dependence : build.getDependencies()) {
			var dependency = dependence.getDependency();
			if (dependence.isRequireSuccessful() && !dependency.isSuccessful()) {
				resubmit(systemUser, dependency, "Resubmitted by dependent build", resubmitBuildIds);
			}
		}
	}

	@Transactional
	@Override
	public void resume(Build build) {
		var buildId = build.getId();
		var jobContext = getJobContext(buildId);
		if (jobContext != null) {
			var jobServer = jobServers.get(jobContext.getJobToken());
			if (jobServer != null) {
				clusterService.runOnServer(jobServer, new ClusterTask<Void>() {

					@Serial
					private static final long serialVersionUID = 1L;

					@Override
					public Void call() {
						var jobContext = getJobContext(buildId);
						if (jobContext != null) {
							var jobRunnable = jobRunnables.get(jobContext.getJobToken());
							if (jobRunnable != null)
								jobRunnable.resume(jobContext);
						}
						return null;
					}

				});
				build.setPaused(false);
				listenerRegistry.post(new BuildUpdated(build));
			}
		}
	}

	@Sessional
	@Override
	public JobShell openShell(Build build, JobTerminal terminal) {
		var jobContext = getJobContext(build.getId());
		if (jobContext != null) {
			var jobToken = jobContext.getJobToken();
			var shellServer = jobServers.get(jobToken);
			if (shellServer != null) {
				clusterService.runOnServer(shellServer, () -> {
					var innerJobContext = getJobContext(jobToken, true);
					var jobRunnable = jobRunnables.get(innerJobContext.getJobToken());
					if (jobRunnable != null) {
						var shell = jobRunnable.openShell(innerJobContext, terminal);
						jobShells.put(terminal.getSessionId(), shell);
					} else {
						throw new ExplicitException("Job shell not ready");
					}
					return null;
				});

				return new JobShell(build.getId(), terminal.getSessionId()) {

					@Serial
					private static final long serialVersionUID = 1L;

					@Override
					public void writeToStdin(String data) {
						clusterService.runOnServer(shellServer, () -> {
							try {
								var shell = jobShells.get(terminal.getSessionId());
								if (shell != null)
									shell.writeToStdin(data);
							} catch (Throwable e) {
								logException("Error sending shell input", e);
							}
							return null;
						});
					}

					@Override
					public void resize(int rows, int cols) {
						clusterService.submitToServer(shellServer, () -> {
							try {
								var shell = jobShells.get(terminal.getSessionId());
								if (shell != null)
									shell.resize(rows, cols);
							} catch (Throwable e) {
								logException("Error resizing shell", e);
							}
							return null;
						});
					}

					@Override
					public void terminate() {
						clusterService.submitToServer(shellServer, () -> {
							try {
								var shell = jobShells.remove(terminal.getSessionId());
								if (shell != null)
									shell.terminate();
							} catch (Throwable e) {
								logException("Error exiting shell", e);
							}
							return null;
						});
					}

				};
			} else {
				throw new ExplicitException("Job shell not ready");
			}
		} else {
			throw new ExplicitException("Job shell not ready");
		}
	}

	@Override
	public Shell getShell(String sessionId) {
		return jobShells.get(sessionId);
	}

	@Override
	public JobContext getJobContext(Long buildId) {
		var result = clusterService.runOnAllServers(() -> {
			for (Map.Entry<String, JobContext> entry : jobContexts.entrySet()) {
				var jobContext = entry.getValue();
				if (jobContext.getBuildId().equals(buildId))
					return jobContext;
			}
			return null;
		});
		return result.values().stream().filter(Objects::nonNull).findFirst().orElse(null);
	}

	@Transactional
	@Override
	public void cancel(Build build) {
		var projectId = build.getProject().getId();
		var buildId = build.getId();
		var userId = User.idOf(SecurityUtils.getUser());
		projectService.submitToActiveServer(projectId, () -> {
			transactionService.run(() -> {
				Build innerBuild = buildService.load(buildId);
				if (!innerBuild.isFinished()) {
					innerBuild.setCanceller(userId != null ? userService.load(userId) : null);
					var future = jobFutures.get(buildId);
					if (future != null) {
						future.cancel(true);
					} else {
						innerBuild.setStatus(Status.CANCELLED);
						innerBuild.setFinishDate(new Date());
					}
					buildService.update(innerBuild);
					if (future == null)
						listenerRegistry.post(new BuildFinished(innerBuild));
				}
			});
			checkSignal.release();
			return null;
		});
	}

	@Listen
	public void on(SystemStarting event) {
		var hazelcastInstance = requireNonNull(clusterService.getHazelcastInstance());
		jobServers = hazelcastInstance.getMap("jobServers");
		sequentialKeys = hazelcastInstance.getMap("seqentialKeys");
		branchSchedules = hazelcastInstance.getReplicatedMap("branchSchedules");
	}
	
	private void cacheBranchSchedules(Project project, String branch, ObjectId commitId) {
		JobAuthorizationContext.push(new JobAuthorizationContext(project, commitId));
		try {
			var schedules = new ArrayList<JobSchedule>();
			if (!commitId.equals(ObjectId.zeroId())) {
				var buildSpec = project.getBuildSpec(commitId);
				if (buildSpec != null) {
					validateBuildSpec(project, commitId, buildSpec);
					var triggerEvent = new ScheduledTimeReaches(project, branch);
					for (var job : buildSpec.getJobMap().values()) {
						for (var trigger : job.getTriggers()) {
							var match = trigger.matches(triggerEvent, job);
							if (match != null) {
								var cronExpression = new CronExpression(((ScheduleTrigger)trigger).getCronExpression());
								schedules.add(new JobSchedule(commitId, job.getName(), cronExpression, match));
							}
						}
					}
				}
			}
			var key = project.getId() + ":" + branch;
			if (schedules.isEmpty())
				branchSchedules.remove(key);
			else
				branchSchedules.put(key, schedules);
		} catch (Throwable e) {
			var message = String.format("Error caching branch schedules (project: %s, branch: %s)", project.getPath(), branch);
			logException(message, e);
		} finally {
			JobAuthorizationContext.pop();
		}
	}

	private void logException(String message, Throwable e) {
		if (ExceptionUtils.find(e, BuildSpecParseException.class) != null 
				|| ExceptionUtils.find(e, ValidationException.class) != null) {
			logger.warn(message, e);
		} else {
			logger.error(message, e);
		}
	}
	
	@Listen
	public void on(SystemStarted event) {
		workExecutionService.submit(CACHE_SCHEDULE_PRIORITY, () -> sessionService.run(() -> {
            for (var projectId : projectService.getActiveIds()) {
                var project = projectService.load(projectId);
                var repository = projectService.getRepository(projectId);
                try {
                    for (var ref : repository.getRefDatabase().getRefsByPrefix(R_HEADS)) {
                        var branch = GitUtils.ref2branch(ref.getName());
                        cacheBranchSchedules(project, branch, ref.getObjectId());
                    }
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }
        }));
		
		maintenanceTaskId = taskScheduler.schedule(new SchedulableTask() {
			
			@Override
			public void execute() {
				if (clusterService.isLeaderServer()) {
					var activeJobTokens = getActiveJobTokens();
					jobServers.removeAll(it -> !activeJobTokens.contains(it.getKey()));
				}
			}

			@Override
			public ScheduleBuilder<?> getScheduleBuilder() {
				return SimpleScheduleBuilder.repeatHourlyForever();
			}
			
		});
		
		branchSchedulesTaskId = taskScheduler.schedule(new SchedulableTask() {
			@Override
			public void execute() {
				if (thread != null) {
					sessionService.run(() -> {
						SecurityUtils.bindAsSystem();
						var user = SecurityUtils.getUser();
						var currentTime = new Date();
						var nextCheckTime = new DateTime(currentTime.getTime()).plusMinutes(1).toDate();
						var activeProjectIds = projectService.getActiveIds();
						for (var entry: branchSchedules.entrySet()) {
							var projectId = Long.valueOf(StringUtils.substringBefore(entry.getKey(), ":"));
							if (activeProjectIds.contains(projectId)) {
								Project project = projectService.load(projectId);
								for (var schedule: entry.getValue()) {
									var match = schedule.getMatch();
									try {
										var commitId = schedule.getCommitId();
										var nextFireTime = schedule.getCronExpression().getNextValidTimeAfter(currentTime);
										if (nextFireTime != null && !nextFireTime.after(nextCheckTime)) {
											List<Map<String, List<String>>> paramMaps;
											ProjectScopedCommit.push(new ProjectScopedCommit(project, commitId));
											try {
												paramMaps = resolveParams(null, null,
														match.getParamMatrix(), match.getExcludeParamMaps());
											} finally {
												ProjectScopedCommit.pop();
											}
											for (var paramMap : paramMaps) {
												var build = submit(user, project, commitId, schedule.getJobName(), paramMap, 
														match.getRefName(), null, null, match.getReason());
												if (build.isFinished()) 
													resubmit(user, build, match.getReason());
											}
										}
									} catch (Exception e) {
										String errorMessage = String.format("Error triggering scheduled job (project: %s, branch: %s)",
												project.getPath(), GitUtils.ref2branch(match.getRefName()));
										logException(errorMessage, e);
									}
								}
							}
						}
					});
				}
			}

			@Override
			public ScheduleBuilder<?> getScheduleBuilder() {
				return SimpleScheduleBuilder.repeatMinutelyForever();
			}
			
		});
		
		thread = new Thread(this);
		thread.start();
	}

	@Sessional
	@Listen
	public void on(RefUpdated event) {
		String branch = GitUtils.ref2branch(event.getRefName());
		if (branch != null) {
			Project project = event.getProject();
			cacheBranchSchedules(project, branch, event.getNewCommitId());
		}
	}
	
	@Listen
	public void on(SystemStopping event) {
		Thread copy = thread;
		thread = null;
		checkSignal.release();
		if (copy != null) {
			try {
				copy.join();
			} catch (InterruptedException ignored) {
			}
		}
		if (branchSchedulesTaskId != null)
			taskScheduler.unschedule(branchSchedulesTaskId);
		if (maintenanceTaskId != null)
			taskScheduler.unschedule(maintenanceTaskId);
	}

	@Listen
	public void on(BuildEvent event) {
		if (event instanceof BuildSubmitted) {
			var build = event.getBuild();
			if (build.getStatus() == Status.WAITING) {
				for (var dependence : build.getDependencies()) {
					var dependency = dependence.getDependency();
					if (!dependency.isFinished()) {
						buildLogService.newLogger(build).log(String.format(
								"Waiting for dependency build %s (job: %s) to finish...",
								dependency.getReference().toString(build.getProject()), dependency.getJobName()));
					}
				}
			}
		}
		if (event instanceof BuildSubmitted || event instanceof BuildPending || event instanceof BuildFinished) {
			clusterService.submitToServer(clusterService.getLeaderServerAddress(), () -> {
				checkSignal.release();
				return null;
			});
		}
	}

	@Override
	public void run() {
		var localServer = clusterService.getLocalServerAddress();

		while (!jobFutures.isEmpty() || thread != null) {
			if (thread == null) {
				for (var execution: jobFutures.values()) 
					execution.cancel(true);
			}
			try {
				if (clusterService.isLeaderServer()) {
					Map<String, Collection<Long>> buildIds = new HashMap<>();
					for (var entry : buildService.queryUnfinished().entrySet()) {
						var buildId = entry.getKey();
						var projectId = entry.getValue();
						String activeServer = projectService.getActiveServer(projectId, false);
						if (activeServer != null && clusterService.getOnlineServers().contains(activeServer)) {
							var buildIdsOfServer = buildIds.computeIfAbsent(activeServer, k -> new ArrayList<>());
							buildIdsOfServer.add(buildId);
						}
					}

					Collection<Future<?>> futures = new ArrayList<>();
					for (var entry : buildIds.entrySet()) {
						var server = entry.getKey();
						var buildIdsOfServer = entry.getValue();
						futures.add(clusterService.submitToServer(server, () -> {
							try {
								while (thread == null)
									Thread.sleep(1000);	
								transactionService.run(() -> {
									for (var buildId : buildIdsOfServer) {
										var build = buildService.load(buildId);
										if (build.getStatus() == Status.WAITING) {
											var unsuccessfulDependency = build.getDependencies().stream()
													.filter(it -> it.isRequireSuccessful() && it.getDependency().isFinished() && it.getDependency().getStatus() != Status.SUCCESSFUL)
													.findFirst();
											if (unsuccessfulDependency.isPresent()) {												
												var unsuccessfulDependencyReference = unsuccessfulDependency.get().getDependency().getReference().toString(build.getProject());
												markBuildError(build, "Dependency build is required to be successful but failed: " + unsuccessfulDependencyReference);
											} else if (build.getDependencies().stream().allMatch(it -> it.getDependency().isFinished())) {
												build.setStatus(Status.PENDING);
												build.setPendingDate(new Date());
												listenerRegistry.post(new BuildPending(build));
											}
										} else if (build.getStatus() == Status.PENDING) {
											var future = jobFutures.get(build.getId());
											if (future == null && thread != null) {
												try {
													jobFutures.put(build.getId(), execute(build));
												} catch (Throwable t) {
													ExplicitException explicitException = find(t, ExplicitException.class);
													if (explicitException != null)
														markBuildError(build, explicitException.getMessage());
													else
														markBuildError(build, Throwables.getStackTraceAsString(t));
												}
											}
										} else if (build.getStatus() == Status.RUNNING) {
											if (jobFutures.get(build.getId()) == null) {
												build.setRunningDate(null);
												build.setPendingDate(new Date());
												build.setRetryDate(null);
												build.getCheckoutPaths().clear();
												build.setStatus(Status.PENDING);
												listenerRegistry.post(new BuildPending(build));
											}
										}
									}
								});
							} catch (Throwable t) {
								logException("Error checking unfinished builds", t);
							}
							return null;
						}));
					}
					for (var future : futures) 
						future.get();
				}
				
				sessionService.run(() -> {
					for (var it = jobFutures.entrySet().iterator(); it.hasNext(); ) {
						Map.Entry<Long, Future<Boolean>> entry = it.next();
						Build build = buildService.get(entry.getKey());
						var future = entry.getValue();
						if (build == null || build.isFinished() 
								|| !localServer.equals(projectService.getActiveServer(build.getProject().getId(), false))) {
							it.remove();
							future.cancel(true);
						} else if (future.isDone()) {
							it.remove();
							var jobLogger = buildLogService.newLogger(build);
							try {
								if (future.get())
									build.setStatus(Status.SUCCESSFUL);
								else
									build.setStatus(Status.FAILED);
								jobLogger.log("Job finished");
							} catch (CancellationException e) {
								build.setStatus(Status.CANCELLED);
							} catch (Throwable t) {
								if (find(t, TimeoutException.class) != null) 
									build.setStatus(Status.TIMED_OUT);
								else 
									build.setStatus(Status.FAILED);
								log(t, jobLogger);
							} finally {
								build.setFinishDate(new Date());
								buildService.update(build);
								listenerRegistry.post(new BuildFinished(build));
							}
						}
					}
				});
				// Wake for changes or shutdown without interrupting an in-progress check.
				if (thread != null || !jobFutures.isEmpty()) {
					checkSignal.tryAcquire(CHECK_INTERVAL, TimeUnit.SECONDS);
					checkSignal.drainPermits();
				}
			} catch (Throwable t) {
				if (ExceptionUtils.find(t, ServerNotFoundException.class) == null) {
					logException("Error checking builds", t);
				}
			}
		}
	}

	@Transactional
	@Listen
	public void on(BuildFinished event) {
		Build build = event.getBuild();

		build.getStepExecutions().values().forEach(stepExecution -> stepExecution.complete(StepExecution.Status.UNKNOWN));
		buildLogService.finish(build);

		JobAuthorizationContext.push(build.getJobAuthorizationContext());
		Build.push(build);
		try {
			JobVariableInterpolator interpolator = new JobVariableInterpolator(build, build.getParamCombination());
			var job = build.getJob();
			if (job == null)
				throw new ExplicitException("Job not found");
			for (PostBuildAction action : job.getPostBuildActions()) {
				try {
					var interpolatedAction = interpolator.interpolateProperties(action);
					if (ActionCondition.parse(job, interpolatedAction.getCondition()).matches(build))
						interpolatedAction.execute(build);
				} catch (Throwable e) {
					String message = String.format("Error processing post build action (project: %s, commit: %s, job: %s, action: %s)",
							build.getProject().getPath(), build.getCommitHash(), build.getJobName(), action.getDescription());
					logException(message, e);
				}
			}
		} catch (Throwable e) {
			String message = String.format("Error processing post build actions (project: %s, commit: %s, job: %s)",
					build.getProject().getPath(), build.getCommitHash(), build.getJobName());
			logException(message, e);
		} finally {
			Build.pop();
			JobAuthorizationContext.pop();
		}
	}

	@Override
	public boolean canPullCode(HttpServletRequest request, Project project) {
		String jobToken = SecurityUtils.getBearerToken(request);
		if (jobToken != null) {
			JobContext jobContext = getJobContext(jobToken, false);
			if (jobContext != null)
				return jobContext.getProjectId().equals(project.getId());
		}
		return false;
	}

	@Override
	public void notifyJobRunning(Long buildId, @Nullable Long agentId) {
		var runningDate = new Date();
		var projectAndToken = transactionService.call(() -> {
			var build = buildService.load(buildId);
			build.setStatus(Status.RUNNING);
			build.setRunningDate(runningDate);
			if (agentId != null)
				build.setAgent(OneDev.getInstance(AgentService.class).load(agentId));
			buildService.update(build);
			listenerRegistry.post(new BuildRunning(build));
			return Map.entry(build.getProject().getId(), build.getToken());
		});
		var jobToken = projectAndToken.getValue();
		projectService.submitToActiveServer(projectAndToken.getKey(), () -> {
			var runningDateRef = jobRunningDates.get(jobToken);
			if (runningDateRef != null)
				runningDateRef.set(runningDate);
			return null;
		});
	}

	@Override
	public boolean runJob(JobContext jobContext, JobRunnable runnable) {
		while (thread == null) {
			try {
				Thread.sleep(100);
			} catch (InterruptedException e) {
				throw new RuntimeException(e);
			}
		}

		String jobToken = jobContext.getJobToken();
		jobServers.put(jobToken, clusterService.getLocalServerAddress());
		jobContexts.put(jobToken, jobContext);
		jobRunnables.put(jobToken, runnable);
		try {
			TaskLogger jobLogger = buildLogService.getLogger(jobToken);
			boolean forwarding = jobLogger == null;
			if (forwarding) {
				var activeServer = projectService.getActiveServer(jobContext.getProjectId(), true);
				jobLogger = new ServerLogger(activeServer, jobContext.getJobToken());
				buildLogService.addLogger(jobToken, jobLogger);
			}
			try {
				return runnable.run(jobLogger);
			} finally {
				if (forwarding)
					buildLogService.removeLogger(jobToken);
			}
		} finally {
			jobRunnables.remove(jobToken);
			jobContexts.remove(jobToken);
			jobServers.remove(jobToken);
		}
	}

	private String normalizeFilePath(String filePath) {
		var normalizedFilePath = filePath.replace('\\', '/');
		normalizedFilePath = Paths.get(normalizedFilePath).normalize().toString();
		normalizedFilePath = normalizedFilePath.replace('\\', '/');
		return normalizedFilePath;
	}

	@Override
	public void reportJobWorkDir(JobContext jobContext, String workDirPath) {
		transactionService.run(() -> {
			Build build = buildService.load(jobContext.getBuildId());
			build.setWorkDirPath(normalizeFilePath(workDirPath));
			CompositeFacade entryFacade = new CompositeFacade(jobContext.getActions());
			entryFacade.traverse((LeafVisitor<Void>) (executable, position) -> {
				if (executable instanceof CheckoutFacade checkoutFacade) {
                    var checkoutPath = workDirPath;
					if (checkoutFacade.getCheckoutPath() != null)
						checkoutPath += "/" + checkoutFacade.getCheckoutPath();
					build.getCheckoutPaths().add(normalizeFilePath(checkoutPath));
				}
				return null;
			}, new ArrayList<>());
			
			buildService.update(build);
		});
	}
	
	@Sessional
	@Override
	public void copyDependencies(JobContext jobContext, File tempDir) {
		Build build = buildService.load(jobContext.getBuildId());
		for (BuildDependence dependence : build.getDependencies()) {
			if (dependence.getArtifacts() != null) {
				Build dependency = dependence.getDependency();

				File targetDir;
				if (dependence.getDestinationPath() != null) {
					// Validate the stored, interpolated value before creating or copying anything.
					var destinationPath = dependence.getDestinationPath();
					var error = PathValidator.checkPath(Path.Type.RELATIVE, destinationPath);
					if (error != null)
						throw new ExplicitException("Invalid dependency destination path '" + destinationPath + "': " + error);
					targetDir = new File(tempDir, destinationPath);
					if (FileUtils.hasSymbolLinks(tempDir, targetDir))
						throw new ExplicitException("Dependency destination path must not contain symbolic links: " + destinationPath);
					FileUtils.createDir(targetDir);
				} else {
					targetDir = tempDir;
				}

				String dependencyActiveServer = requireNonNull(projectService.getActiveServer(dependency.getProject().getId(), true));
				if (dependencyActiveServer.equals(clusterService.getLocalServerAddress())) {
					LockUtils.read(dependency.getArtifactsLockName(), () -> {
						File artifactsDir = dependency.getArtifactsDir();
						if (artifactsDir.exists()) {
							PatternSet patternSet = PatternSet.parse(dependence.getArtifacts());
							patternSet.getExcludes().add(Project.SHARE_TEST_DIR + "/**");
							int baseLen = artifactsDir.getAbsolutePath().length() + 1;
							for (File file : FileUtils.listFiles(artifactsDir, patternSet.getIncludes(), patternSet.getExcludes())) {
								FileUtils.copyFile(file,
										new File(targetDir, file.getAbsolutePath().substring(baseLen)));
							}
						}
						return null;
					});
				} else {
					String serverUrl = clusterService.getServerUrl(dependencyActiveServer);
                    try (Client client = ClientBuilder.newClient()) {
                        WebTarget target = client.target(serverUrl).path("~api/cluster/artifacts")
                                .queryParam("projectId", dependency.getProject().getId())
                                .queryParam("buildNumber", dependency.getNumber())
                                .queryParam("artifacts", dependence.getArtifacts());
                        Invocation.Builder builder = target.request();
                        builder.header(HttpHeaders.AUTHORIZATION, KubernetesHelper.BEARER + " "
                                + clusterService.getCredential());

                        try (Response response = builder.get()) {
                            KubernetesHelper.checkStatus(response);
                            try (InputStream is = response.readEntity(InputStream.class)) {
                                TarUtils.untar(is, targetDir, false);
                            } catch (IOException e) {
                                throw new RuntimeException(e);
                            }
                        }
                    }
				}
			}
		}
	}

	@Override
	public ServerStepResult runServerStep(JobContext jobContext, List<Integer> stepPosition,
											 File inputDir, Map<String, String> placeholderValues,
											 boolean callByAgent, TaskLogger logger) {
		String activeServer = requireNonNull(projectService.getActiveServer(jobContext.getProjectId(), true));
		if (activeServer.equals(clusterService.getLocalServerAddress())) {
			Thread thread = Thread.currentThread();
			Collection<Thread> threads = serverStepThreads.get(jobContext.getJobToken());
			if (callByAgent && threads != null) synchronized (threads) {
				threads.add(thread);
			}
			try {
				List<Action> actions = jobActions.get(jobContext.getJobToken());
				if (actions != null) {
					ServerSideFacade serverSideFacade = (ServerSideFacade) LeafFacade.of(actions, stepPosition);
					var serverSideStep = (ServerSideStep) serverSideFacade.getStep();
					var transformedServerSideStep = new EditableStringTransformer(t -> replacePlaceholders(t, placeholderValues)).transformProperties(serverSideStep, Interpolative.class);					
					return transformedServerSideStep.run(jobContext.getBuildId(), inputDir, logger);
				} else {
					throw new IllegalStateException("Job actions not found");
				}
			} finally {
				if (callByAgent && threads != null) synchronized (threads) {
					threads.remove(thread);
				}
			}
		} else {
			String serverUrl = clusterService.getServerUrl(activeServer);
			return JobHelper.runServerStep(sslFactory, serverUrl, jobContext.getJobToken(), 
					stepPosition, inputDir, Lists.newArrayList("**"), Lists.newArrayList(), 
					placeholderValues, logger);
		}
	}
	
	private Collection<String> getActiveJobTokens() {
		var activeJobTokens = new HashSet<String>();
		for (var value: clusterService.runOnAllServers(() -> new HashSet<>(jobContexts.keySet())).values()) {
			activeJobTokens.addAll(value);
		}
		return activeJobTokens;
	}
	
}
