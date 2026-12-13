package io.onedev.server.web.page.project.commits;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Set;
import java.util.stream.Collectors;

import jakarta.persistence.EntityNotFoundException;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.wicket.Component;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.WebPage;
import org.apache.wicket.markup.html.link.BookmarkablePageLink;
import org.apache.wicket.request.mapper.parameter.PageParameters;
import org.apache.wicket.util.tester.WicketTester;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.server.OneDev;
import io.onedev.server.job.match.JobMatchContext;
import io.onedev.server.model.Build;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.support.administration.jobexecutor.JobExecutor;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.BuildService;
import io.onedev.server.service.ProjectService;
import io.onedev.server.util.ProjectScopedBranch;
import io.onedev.server.web.component.build.side.BuildSidePanel;
import io.onedev.server.web.component.svg.SpriteImageResolver;
import io.onedev.server.web.translation.TranslationResolver;

class CommitDetailPageTest {

	private WicketTester tester;
	private MockedStatic<OneDev> oneDev;
	private MockedStatic<SecurityUtils> security;
	private final Project project = mock(Project.class);
	private final BuildService builds = mock(BuildService.class);
	private final Build build = new Build();
	private final PullRequest request = new PullRequest();
	private RevCommit commit;

	@BeforeEach
	void setUp() throws Exception {
		tester = new WicketTester();
		tester.getApplication().getPageSettings().addComponentResolver(new SpriteImageResolver());
		tester.getApplication().getPageSettings().addComponentResolver(new TranslationResolver());
		tester.getApplication().getResourceSettings().setThrowExceptionOnMissingResource(false);
		var server = mock(OneDev.class);
		when(server.isReady()).thenReturn(true);
		var projects = mock(ProjectService.class);
		when(projects.findByPath("project")).thenReturn(project);
		when(projects.load(2L)).thenReturn(project);
		oneDev = mockStatic(OneDev.class);
		oneDev.when(OneDev::getInstance).thenReturn(server);
		oneDev.when(() -> OneDev.getInstance(ProjectService.class)).thenReturn(projects);
		oneDev.when(() -> OneDev.getInstance(ObjectMapper.class)).thenReturn(new ObjectMapper());
		security = mockStatic(SecurityUtils.class);
		security.when(() -> SecurityUtils.canReadCode(project)).thenReturn(true);
		security.when(() -> SecurityUtils.canAccessProject(project)).thenReturn(true);
		commit = RevCommit.parse(("tree " + "a".repeat(40) + "\n\nTest commit\n").getBytes(UTF_8));
		when(project.getId()).thenReturn(2L);
		when(project.getPath()).thenReturn("project");
		when(project.getActiveServer(false)).thenReturn("local");
		when(project.getObjectId(commit.name(), true)).thenReturn(commit.copy());
		when(project.getRevCommit(commit.copy(), true)).thenReturn(commit);
		request.setId(4L);
		request.setNumber(7L);
		request.setTitle("Update release");
		request.setSourceProject(project);
		request.setTargetProject(project);
		request.setSourceBranch("release");
		request.setTargetBranch("topic");
		build.setId(12L);
		build.setNumber(6L);
		build.setJobName("verify");
		build.setProject(project);
		build.setRequest(request);
		build.setCommitHash(commit.name());
		build.setRefName(request.getBuildRef());
		build.setContributingBranches(Set.of(new ProjectScopedBranch(project, "release"),
				new ProjectScopedBranch(project, "topic"), new ProjectScopedBranch(project, "main")));
		when(builds.get(12L)).thenReturn(build);
	}

	@AfterEach
	void tearDown() {
		security.close();
		oneDev.close();
		tester.destroy();
	}

	@Test
	void commitLinkFromAnOlderBuildUsesThatBuildsBranches() throws Exception {
		request.setTargetBranch("main");
		request.setBuildCommit("b".repeat(40), request.getSourceAndTargetBranches());
		var panel = new BuildSidePanel("side") {
			@Override
			protected Build getBuild() {
				return build;
			}

			@Override
			protected Component newDeleteLink(String id) {
				return new WebMarkupContainer(id);
			}
		};
		new WebPage() {}.add(panel);
		panel.internalInitialize();
		var link = (BookmarkablePageLink<?>) panel.get("general:commit");
		assertEquals(CommitDetailPage.class, link.getPageClass());
		var context = open(link.getPageParameters()).getJobAuthorizationContext();
		var executor = mock(JobExecutor.class);
		when(executor.isApplicable(any())).thenReturn(true);
		assertTrue(context.isExecutorAuthorized(executor, build.getJobName()));
		var matches = ArgumentCaptor.forClass(JobMatchContext.class);
		verify(executor, times(3)).isApplicable(matches.capture());
		assertEquals(Set.of("release", "topic", "main"),
				matches.getAllValues().stream().map(JobMatchContext::getBranch).collect(Collectors.toSet()));
		verify(builds).get(build.getId());
	}

	@Test
	void rejectsBuildIdFromAnotherCommitOrProject() throws Exception {
		var state = new CommitDetailPage.State();
		state.revision = commit.name();
		state.buildId = build.getId();
		var page = open(CommitDetailPage.paramsOf(project, state));
		build.setCommitHash("b".repeat(40));
		assertThrows(EntityNotFoundException.class, page::getJobAuthorizationContext);
		build.setCommitHash(commit.name());
		build.setProject(mock(Project.class));
		assertThrows(EntityNotFoundException.class, page::getJobAuthorizationContext);
	}

	private CommitDetailPage open(PageParameters params) throws Exception {
		var page = new CommitDetailPage(params);
		FieldUtils.writeField(page, "buildService", builds, true);
		return page;
	}
}
