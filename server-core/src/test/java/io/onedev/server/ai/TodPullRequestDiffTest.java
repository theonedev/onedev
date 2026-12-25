package io.onedev.server.ai;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.eclipse.jgit.lib.ObjectId;
import org.junit.jupiter.api.Test;

import io.onedev.commons.loader.AppLoader;
import io.onedev.server.cluster.ClusterService;
import io.onedev.server.cluster.ClusterTask;
import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.git.AbstractGitTest;
import io.onedev.server.git.ComparisonBase;
import io.onedev.server.git.service.DefaultGitService;
import io.onedev.server.git.service.GitService;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.User;
import io.onedev.server.persistence.SessionService;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.service.SettingService;
import io.onedev.server.xodus.PullRequestInfoService;

class TodPullRequestDiffTest extends AbstractGitTest {

	@Test
	void comparesSelectedUpdatesAndAppliesReviewExclusionsOnlyOnRequest() throws Exception {
		var project = new Project();
		project.setId(1L);
		project.setPath("team/app");
		project.getAiSetting().setExcludedReviewFiles("generated/** -generated/keep");
		var request = new PullRequest();
		request.setId(7L);
		request.setTargetProject(project);
		request.setTargetBranch("main");

		var projects = mock(ProjectService.class);
		when(projects.findByPath("team/app")).thenReturn(project);
		when(projects.load(1L)).thenReturn(project);
		when(projects.getRepository(1L)).thenReturn(git.getRepository());
		when(projects.runOnActiveServer(eq(1L), any())).thenAnswer(it -> it.getArgument(1, ClusterTask.class).call());
		when(AppLoader.getInstance(ProjectService.class)).thenReturn(projects);
		var gitService = new DefaultGitService(projects, mock(SettingService.class), mock(SessionService.class),
				mock(ClusterService.class), mock(ListenerRegistry.class));
		var info = mock(PullRequestInfoService.class);
		when(info.getComparisonBaseCache(1L)).thenReturn(mock(ComparisonBase.Cache.class));
		FieldUtils.writeField(gitService, "pullRequestInfoService", info, true);
		when(AppLoader.getInstance(GitService.class)).thenReturn(gitService);
		var requests = mock(PullRequestService.class);
		when(requests.find(project, 42L)).thenReturn(request);
		var resource = new TodResource();
		FieldUtils.writeField(resource, "pullRequestService", requests, true);
		FieldUtils.writeField(resource, "gitService", gitService, true);

		var base = ObjectId.fromString(addFileAndCommit("generated/old", "move me", "Base"));
		project.cacheObjectId("refs/heads/main", base);
		rm("generated/old");
		addFile("moved", "move me");
		addFile("generated/keep", "visible");
		addUpdate(request, base, commit("First"));
		addUpdate(request, base, addFileAndCommit("generated/new", "hidden", "Second"));

		try (var security = mockStatic(SecurityUtils.class)) {
			var ref = "team/app#42";
			assertThrows(UnauthenticatedException.class, () -> resource.getPullRequestDiff(null, ref, 0, null, false));
			security.when(SecurityUtils::getUser).thenReturn(new User());
			assertThrows(UnauthorizedException.class, () -> resource.getPullRequestDiff(null, ref, 0, null, true));
			security.when(() -> SecurityUtils.canReadCode(project)).thenReturn(true);

			var full = resource.getPullRequestDiff(null, ref, 0, null, false);
			assertTrue(full.contains("rename to moved"));
			assertTrue(full.contains("+hidden"));
			var first = resource.getPullRequestDiff(null, ref, 0, 1, false);
			assertTrue(first.contains("rename to moved"));
			assertFalse(first.contains("+hidden"));
			var review = resource.getPullRequestDiff(null, ref, 0, null, true);
			assertTrue(review.contains("+visible"));
			assertFalse(review.contains("moved"));
			assertFalse(review.contains("+hidden"));
			var second = resource.getPullRequestDiff(null, ref, 1, null, false);
			assertTrue(second.contains("+hidden"));
			assertFalse(second.contains("+visible"));
			assertEquals("", resource.getPullRequestDiff(null, ref, 1, 2, true));
			assertThrows(NotAcceptableException.class, () -> resource.getPullRequestDiff(null, ref, 0, 3, false));
		}
	}

	private void addUpdate(PullRequest request, ObjectId base, String head) {
		var update = new PullRequestUpdate();
		update.setId(request.getUpdates().size() + 1L);
		update.setRequest(request);
		update.recordTarget(base);
		update.setHeadCommitHash(head);
		request.getUpdates().add(update);
	}

}
