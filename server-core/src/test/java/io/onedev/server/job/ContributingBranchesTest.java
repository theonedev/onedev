package io.onedev.server.job;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.OneDev;
import io.onedev.server.event.project.pullrequest.PullRequestChanged;
import io.onedev.server.model.Build;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestChange;
import io.onedev.server.model.support.administration.GroovyScript;
import io.onedev.server.model.support.administration.jobexecutor.JobExecutor;
import io.onedev.server.model.support.build.JobSecret;
import io.onedev.server.model.support.pullrequest.MergePreview;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestDiscardData;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestMergeData;
import io.onedev.server.service.ProjectService;
import io.onedev.server.util.ProjectScopedBranch;
import org.eclipse.jgit.lib.ObjectId;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ContributingBranchesTest {

	private final Project project = mock(Project.class);
	private final PullRequest request = new PullRequest();
	private final ObjectId commit = ObjectId.fromString("a".repeat(40));

	private Set<ProjectScopedBranch> branches(Project source, String sourceBranch, String targetBranch) {
		when(project.getId()).thenReturn(1L);
		request.setSourceProject(source);
		request.setSourceBranch(sourceBranch);
		request.setTargetProject(project);
		request.setTargetBranch(targetBranch);
		return request.getSourceAndTargetBranches();
	}

	@Test
	void queuedBuildKeepsItsStackInputsAcrossRetargetAndClose() {
		var original = new HashSet<>(branches(project, "topic", "main"));
		original.add(new ProjectScopedBranch(project, "release"));
		request.setSourceBranch("release");
		request.setTargetBranch("main");
		request.setStatus(PullRequest.Status.MERGED);
		request.setBuildCommit(commit.name(), request.getSourceAndTargetBranches());

		var build = new Build();
		build.setCommitHash(commit.name());
		build.setRequest(request);
		build.setProject(project);
		build.setContributingBranches(original);
		original.clear();
		var context = build.getJobAuthorizationContext();
		var script = new GroovyScript();
		script.setJobAuthorization("on branch \"release\", \"main\"");
		assertFalse(context.isScriptAuthorized(script));
		script.setJobAuthorization("on branch \"**\"");
		assertTrue(context.isScriptAuthorized(script));
		assertFalse(request.isCurrentBuild(build));
		assertEquals(Set.of(new ProjectScopedBranch(project, "release"), new ProjectScopedBranch(project, "topic"),
				new ProjectScopedBranch(project, "main")), build.getContributingBranches());
	}

	@Test
	void forkChecksSourceAndTargetProjectsAndUsesCommitReachabilityForSecrets() {
		var fork = mock(Project.class);
		when(fork.getId()).thenReturn(2L);
		var snapshot = branches(fork, "work", "main");
		assertEquals(Set.of(new ProjectScopedBranch(fork, "work"), new ProjectScopedBranch(project, "main")), snapshot);
		request.setTargetBranch("next");
		var context = new JobAuthorizationContext(project, commit, snapshot);
		var secret = new JobSecret();
		secret.setName("test");
		secret.setValue("fixture");
		secret.setAuthorization("on branch \"main\"");
		when(project.getHierarchyJobSecrets()).thenReturn(List.of(secret));
		when(project.isCommitOnBranch(commit, "main")).thenReturn(false);
		assertThrows(ExplicitException.class, () -> context.getSecretValue("test"));
		when(project.isCommitOnBranch(commit, "main")).thenReturn(true);
		assertEquals("fixture", context.getSecretValue("test"));
		assertEquals("fixture", new JobAuthorizationContext(project, commit).getSecretValue("test"));
		secret.setAuthorization(null);
		assertEquals("fixture", context.getSecretValue("test"));

		var executor = mock(JobExecutor.class);
		when(executor.isApplicable(argThat(it -> it.getProject() == fork && it.getBranch().equals("work")
				|| it.getProject() == project && it.getBranch().equals("main")))).thenReturn(true);
		try (var oneDev = mockStatic(OneDev.class)) {
			var projects = mock(ProjectService.class);
			oneDev.when(() -> OneDev.getInstance(ProjectService.class)).thenReturn(projects);
			when(projects.get(2L)).thenReturn(fork);
			assertTrue(context.isExecutorAuthorized(executor, "test"));

			request.setSourceProject(null);
			when(projects.get(2L)).thenReturn(null);
			assertFalse(context.isExecutorAuthorized(executor, "test"));
		}
	}

	@Test
	void closeEventsKeepTheCommitAndBranchesTheyWereCreatedWith() {
		branches(project, "topic", "main");
		var change = new PullRequestChange();
		change.setRequest(request);
		change.setData(new PullRequestDiscardData());
		when(project.getObjectId("refs/heads/main", false)).thenReturn(commit);
		var discard = spy(new PullRequestChanged(change, null));
		doReturn(project).when(discard).getProject();

		var preview = new MergePreview();
		var mergedCommit = ObjectId.fromString("b".repeat(40));
		preview.setMergeCommitHash(mergedCommit.name());
		preview.setContributingBranches(Set.of(new ProjectScopedBranch(project, "feature"),
				new ProjectScopedBranch(project, "topic"), new ProjectScopedBranch(project, "main")));
		request.setMergePreview(preview);
		change.setData(new PullRequestMergeData(null));
		var merge = spy(new PullRequestChanged(change, null));
		doReturn(project).when(merge).getProject();

		request.setMergePreview(null);
		request.setTargetBranch("release");
		assertEquals(commit, discard.getProjectScopedCommit().getCommitId());
		assertEquals(Set.of(new ProjectScopedBranch(project, "main")), discard.getContributingBranches());
		assertEquals(mergedCommit, merge.getProjectScopedCommit().getCommitId());
		assertEquals(preview.getContributingBranches(), merge.getContributingBranches());
	}

	@Test
	void discardedForkBuildUsesOnlyItsRecordedTarget() {
		var fork = mock(Project.class);
		when(fork.getId()).thenReturn(2L);
		branches(fork, "topic", "main");
		var change = new PullRequestChange();
		change.setRequest(request);
		change.setData(new PullRequestDiscardData());
		when(project.getObjectId("refs/heads/main", false)).thenReturn(commit);
		var discard = new PullRequestChanged(change, null);
		var context = new JobAuthorizationContext(project, commit, discard.getContributingBranches());

		request.setTargetBranch("release");
		var executor = mock(JobExecutor.class);
		when(executor.isApplicable(argThat(it -> it.getProject() == project && "main".equals(it.getBranch()))))
				.thenReturn(true);
		assertTrue(context.isExecutorAuthorized(executor, "test"));

		var secret = new JobSecret();
		secret.setName("test");
		secret.setValue("fixture");
		secret.setAuthorization("on branch \"main\"");
		when(project.getHierarchyJobSecrets()).thenReturn(List.of(secret));
		assertEquals("fixture", context.getSecretValue("test"));
		secret.setAuthorization("on branch \"release\"");
		when(project.isCommitOnBranch(commit, "release")).thenReturn(true);
		assertThrows(ExplicitException.class, () -> context.getSecretValue("test"));

		request.setSourceProject(null);
		assertTrue(context.isExecutorAuthorized(executor, "test"));
	}

	@Test
	void pullRequestAuthorizationRequiresRecordedBranches() {
		var snapshot = branches(project, "release", "main");
		request.setBuildCommit(commit.name(), snapshot);
		assertEquals(snapshot, request.getContributingBranchesForCommit(commit));
		var otherCommit = ObjectId.fromString("b".repeat(40));
		assertThrows(IllegalArgumentException.class, () -> request.getContributingBranchesForCommit(otherCommit));
		var preview = new MergePreview();
		preview.setMergeCommitHash(otherCommit.name());
		preview.setContributingBranches(Set.of());
		request.setMergePreview(preview);
		assertThrows(IllegalArgumentException.class, () -> request.getContributingBranchesForCommit(otherCommit));
		preview.setContributingBranches(snapshot);
		assertEquals(snapshot, request.getContributingBranchesForCommit(otherCommit));
		request.setBuildCommit(commit.name(), null);
		assertThrows(IllegalArgumentException.class, () -> request.getContributingBranchesForCommit(commit));
		request.setBuildCommit(commit.name(), Set.of());
		assertThrows(IllegalArgumentException.class, () -> request.getContributingBranchesForCommit(commit));
	}

}
