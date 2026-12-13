package io.onedev.server.job;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import jakarta.validation.Validator;

import org.eclipse.jgit.lib.ObjectId;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import io.onedev.commons.loader.AppLoader;
import io.onedev.commons.loader.AppLoaderMocker;
import io.onedev.commons.utils.ExplicitException;
import io.onedev.commons.utils.TaskLogger;
import io.onedev.server.buildspec.BuildSpec;
import io.onedev.server.buildspec.job.Job;
import io.onedev.server.buildspec.job.JobDependency;
import io.onedev.server.buildspec.job.trigger.PullRequestUpdateTrigger;
import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.event.project.pullrequest.PullRequestBuildCommitUpdated;
import io.onedev.server.job.match.JobMatch;
import io.onedev.server.model.Build;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.model.support.administration.jobexecutor.JobExecutor;
import io.onedev.server.model.support.build.JobSecret;
import io.onedev.server.model.support.code.BuildRequirement;
import io.onedev.server.persistence.SessionService;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.BuildService;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.UserService;
import io.onedev.server.util.ProjectScopedBranch;

class DefaultJobServiceTest extends AppLoaderMocker {

	private static final ObjectId COMMIT = ObjectId.fromString("a".repeat(40));
	private static final Set<ProjectScopedBranch> STACK = Set.of(new ProjectScopedBranch(2L, "release"),
			new ProjectScopedBranch(2L, "topic"), new ProjectScopedBranch(2L, "main"));
	private static final String TRUNKS = "on branch \"release\", \"main\"";

	@Mock private BuildService builds;
	@Mock private ProjectService projects;
	@Mock private PullRequestService requests;
	@Mock private TransactionService transactions;
	@Mock private SessionService sessions;
	@Mock private SettingService settings;
	@Mock private UserService users;
	@Mock private ListenerRegistry listeners;
	@Mock private Validator validator;
	@InjectMocks private DefaultJobService jobs;

	private final Project project = mock(Project.class);
	private final PullRequest request = spy(new PullRequest());
	private final User user = new User();
	private final Job verifyJob = new Job();
	private final BuildSpec spec = new BuildSpec();

	@Override
	protected void setup() {
		user.setId(1L);
		when(project.getId()).thenReturn(2L);
		when(project.getPath()).thenReturn("project");
		request.setId(3L);
		request.setNumber(7L);
		request.setSourceProject(project);
		request.setTargetProject(project);
		request.setSourceBranch("release");
		request.setTargetBranch("topic");
		request.setBuildCommit(COMMIT.name(), STACK);
		verifyJob.setName("verify");
		spec.setJobs(List.of(verifyJob));
		when(project.getBuildSpec(COMMIT)).thenReturn(spec);
		when(AppLoader.getInstance(ProjectService.class)).thenReturn(projects);
		when(projects.load(2L)).thenReturn(project);
		when(AppLoader.getInstance(PullRequestService.class)).thenReturn(requests);
		when(requests.load(3L)).thenReturn(request);
		doAnswer(call -> {
			call.<Runnable>getArgument(0).run();
			return null;
		}).when(transactions).mustRunAfterTransaction(any());
	}

	@Override
	protected void teardown() {
	}

	private void retargetToMain() {
		request.setTargetBranch("main");
		request.setBuildCommit(COMMIT.name(), request.getSourceAndTargetBranches());
	}

	@Test
	void queuedStackBuildAndItsDependencyUseOriginalBranchesOnRerun() throws Exception {
		var prepare = new Job();
		prepare.setName("prepare");
		var dependency = new JobDependency();
		dependency.setJobName("prepare");
		verifyJob.setJobDependencies(List.of(dependency));
		verifyJob.setTriggers(List.of(new PullRequestUpdateTrigger()));
		spec.setJobs(List.of(prepare, verifyJob));
		doReturn(new BuildRequirement(List.of("verify"), true)).when(request).getBuildRequirement();

		var secret = new JobSecret();
		secret.setName("publish");
		secret.setAuthorization(TRUNKS);
		secret.setValue("fixture");
		when(project.getHierarchyJobSecrets()).thenReturn(List.of(secret));
		var trunksOnly = mock(JobExecutor.class);
		var rule = JobMatch.parse(TRUNKS, true, true);
		when(trunksOnly.isEnabled()).thenReturn(true);
		when(trunksOnly.isApplicable(any())).thenAnswer(call -> rule.matches(call.getArgument(0)));
		var unrestricted = mock(JobExecutor.class);
		when(unrestricted.isEnabled()).thenReturn(true);
		when(unrestricted.isApplicable(any())).thenReturn(true);
		when(settings.getJobExecutors()).thenReturn(List.of(trunksOnly, unrestricted));

		jobs.on(new PullRequestBuildCommitUpdated(request));
		var queued = ArgumentCaptor.forClass(Runnable.class);
		verify(sessions).runAsyncAfterCommit(queued.capture());
		retargetToMain();
		try (var security = mockStatic(SecurityUtils.class)) {
			security.when(SecurityUtils::getUser).thenReturn(user);
			queued.getValue().run();
		}
		var created = ArgumentCaptor.forClass(Build.class);
		verify(builds, times(2)).create(created.capture());
		var build = created.getValue();
		var upstream = build.getDependencies().iterator().next().getDependency();
		assertEquals("verify", build.getJobName());
		assertSame(created.getAllValues().get(0), upstream);
		for (var submitted : List.of(build, upstream)) {
			assertEquals(STACK, submitted.getContributingBranches());
			assertThrows(ExplicitException.class, () -> submitted.getJobAuthorizationContext().getSecretValue("publish"));
			assertSame(unrestricted, selectExecutor(submitted));
		}

		// The same SHA now has a reviewed branch path. Both resources are usable for this new build.
		var current = submit();
		assertEquals("fixture", current.getJobAuthorizationContext().getSecretValue("publish"));
		assertSame(trunksOnly, selectExecutor(current));

		build.setId(10L);
		upstream.setId(11L);
		for (var submitted : List.of(build, upstream))
			submitted.setStatus(Build.Status.FAILED);
		when(validator.validate(spec)).thenAnswer(call -> {
			var context = JobAuthorizationContext.get();
			assertNotNull(context);
			assertThrows(ExplicitException.class, () -> context.getSecretValue("publish"));
			return Set.of();
		});
		jobs.resubmit(user, build, "retry");
		for (var retried : List.of(build, upstream)) {
			verify(builds).update(same(retried));
			assertEquals(Build.Status.WAITING, retried.getStatus());
			assertEquals(STACK, retried.getContributingBranches());
			assertThrows(ExplicitException.class, () -> retried.getJobAuthorizationContext().getSecretValue("publish"));
			assertSame(unrestricted, selectExecutor(retried));
		}
	}

	private JobExecutor selectExecutor(Build build) throws Exception {
		var method = DefaultJobService.class.getDeclaredMethod("getJobExecutor", Build.class, String.class, TaskLogger.class);
		method.setAccessible(true);
		return (JobExecutor) method.invoke(jobs, build, null, mock(TaskLogger.class));
	}

	@Test
	void pullRequestSubmissionRequiresTargetProjectAndRecordedBranches() {
		var fork = mock(Project.class);
		assertThrows(IllegalArgumentException.class, () -> jobs.submit(user, fork, COMMIT, "verify", Map.of(),
				request.getBuildRef(), request, STACK, null, "run"));
		assertThrows(IllegalArgumentException.class, () -> jobs.submit(user, project, COMMIT, "verify", Map.of(),
				request.getBuildRef(), request, null, null, "run"));
		assertThrows(IllegalArgumentException.class, () -> jobs.submit(user, project, COMMIT, "verify", Map.of(),
				request.getBuildRef(), request, Set.of(), null, "run"));
		verifyNoInteractions(builds);
	}

	@Test
	void reusesBuildOnlyWhenContributingBranchesAlsoMatch() {
		var original = submit();
		when(builds.query(project, COMMIT, "verify", request.getBuildRef(), Optional.of(request),
				Optional.empty(), Map.of())).thenReturn(List.of(original));
		request.setBuildCommit(COMMIT.name(), Set.of(new ProjectScopedBranch(project, "main"),
				new ProjectScopedBranch(project, "topic"), new ProjectScopedBranch(project, "release")));
		assertSame(original, submit());
		retargetToMain();
		var current = submit();
		assertNotSame(original, current);
		assertEquals(request.getSourceAndTargetBranches(), current.getContributingBranches());
		assertEquals(STACK, original.getContributingBranches());
		when(builds.query(project, COMMIT, "verify", request.getBuildRef(), Optional.of(request),
				Optional.empty(), Map.of())).thenReturn(List.of(original, current));
		assertSame(current, submit());
		var fork = new Project();
		fork.setId(4L);
		request.setSourceProject(fork);
		request.setBuildCommit(COMMIT.name(), request.getSourceAndTargetBranches());
		var forkBuild = submit();
		assertNotSame(current, forkBuild);
		assertFalse(request.isCurrentBuild(current));
		assertTrue(request.isCurrentBuild(forkBuild));
		verify(builds, times(3)).create(any());
	}

	private Build submit() {
		return jobs.submit(user, project, COMMIT, "verify", Map.of(), request.getBuildRef(), request, null, "run");
	}
}
