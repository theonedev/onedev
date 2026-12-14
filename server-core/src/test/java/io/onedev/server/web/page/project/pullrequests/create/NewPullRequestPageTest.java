package io.onedev.server.web.page.project.pullrequests.create;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import java.util.List;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.wicket.util.tester.WicketTester;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.onedev.server.OneDev;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.web.component.svg.SpriteImageResolver;
import io.onedev.server.web.page.project.ProjectPage;
import io.onedev.server.web.translation.TranslationResolver;

class NewPullRequestPageTest {

	@ParameterizedTest
	@CsvSource({
			"readable, 2:main, 1:topic",
			"readable, 1:main, 2:topic",
			"readable, 2:main,",
			"readable, , 2:topic",
			"restricted, 1:main, 1:topic"
	})
	void deniesUnreadableProjectsBeforeResolvingBranchesOrPreparingDraft(String path, String target,
			String source) throws Exception {
		var tester = new WicketTester();
		tester.getApplication().getPageSettings().addComponentResolver(new SpriteImageResolver());
		tester.getApplication().getPageSettings().addComponentResolver(new TranslationResolver());
		try (var oneDev = mockStatic(OneDev.class); var security = mockStatic(SecurityUtils.class)) {
			var server = mock(OneDev.class);
			when(server.isReady()).thenReturn(true);
			oneDev.when(OneDev::getInstance).thenReturn(server);
			var projects = mock(ProjectService.class);
			oneDev.when(() -> OneDev.getInstance(ProjectService.class)).thenReturn(projects);
			var user = mock(User.class);
			security.when(SecurityUtils::getAuthUser).thenReturn(user);
			var readable = mockProject(projects, 1L, "readable");
			var restricted = mockProject(projects, 2L, "restricted");
			security.when(() -> SecurityUtils.canAccessProject(any(Project.class))).thenReturn(true);
			security.when(() -> SecurityUtils.canWorkOnProject(any(Project.class))).thenReturn(true);
			security.when(() -> SecurityUtils.canReadCode(readable)).thenReturn(true);

			var params = ProjectPage.paramsOf(path);
			if (target != null)
				params.set("target", target);
			if (source != null)
				params.set("source", source);
			var page = new NewPullRequestPage(params);
			var requests = mock(PullRequestService.class);
			FieldUtils.writeField(page, "pullRequestService", requests, true);
			assertThrows(UnauthorizedException.class, page::internalInitialize);
			page.detach();

			security.verify(() -> SecurityUtils.canReadCode(restricted));
			verifyNoInteractions(requests);
			for (var project : List.of(readable, restricted)) {
				verify(project, never()).getBranchRefs();
				verify(project, never()).getDefaultBranch();
				verify(project, never()).getObjectId(any(), anyBoolean());
			}
		} finally {
			tester.destroy();
		}
	}

	private Project mockProject(ProjectService projects, Long id, String path) {
		var project = mock(Project.class);
		when(project.getId()).thenReturn(id);
		when(project.getActiveServer(false)).thenReturn("local");
		when(projects.findByPath(path)).thenReturn(project);
		when(projects.load(id)).thenReturn(project);
		return project;
	}
}
