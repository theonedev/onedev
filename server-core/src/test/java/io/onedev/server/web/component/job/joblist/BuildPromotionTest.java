package io.onedev.server.web.component.job.joblist;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.Serializable;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.markup.Markup;
import org.apache.wicket.markup.html.WebPage;
import org.apache.wicket.util.tester.WicketTester;
import org.eclipse.jgit.lib.ObjectId;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.onedev.commons.loader.AppLoader;
import io.onedev.server.annotation.Editable;
import io.onedev.server.annotation.Shallow;
import io.onedev.server.buildspec.BuildSpec;
import io.onedev.server.buildspec.job.Job;
import io.onedev.server.buildspec.param.ParamUtils;
import io.onedev.server.buildspec.param.spec.choiceparam.ChoiceParam;
import io.onedev.server.job.JobService;
import io.onedev.server.model.Build;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.model.support.administration.jobexecutor.JobExecutor;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.BuildService;
import io.onedev.server.util.ProjectScopedBranch;
import io.onedev.server.web.component.RepeatingView;
import io.onedev.server.web.component.job.BuildOptionModalPanel;
import io.onedev.server.web.component.job.RunJobLink;
import io.onedev.server.web.component.svg.SpriteImageResolver;
import io.onedev.server.web.page.base.BasePage;
import io.onedev.server.web.translation.TranslationResolver;
import io.onedev.server.xodus.CommitInfoService;
import jakarta.validation.Validator;

class BuildPromotionTest {

	@Editable
	public static class Parameters implements Serializable {
	}

	@ParameterizedTest(name = "promotion after retarget, with job parameters = {0}")
	@ValueSource(booleans = {false, true})
	void submitsWithTheSourceBuildsRecordedBranches(boolean withParameters) throws Exception {
		var tester = new WicketTester();
		tester.getApplication().getPageSettings().addComponentResolver(new SpriteImageResolver());
		tester.getApplication().getPageSettings().addComponentResolver(new TranslationResolver());
		tester.getApplication().getResourceSettings().setThrowExceptionOnMissingResource(false);
		try (var security = mockStatic(SecurityUtils.class); var params = mockStatic(ParamUtils.class)) {
			var project = mock(Project.class);
			when(project.getPath()).thenReturn("project");
			when(project.getId()).thenReturn(2L);
			var request = new PullRequest();
			request.setId(3L);
			request.setNumber(7L);
			request.setSourceProject(project);
			request.setTargetProject(project);
			request.setSourceBranch("release");
			request.setTargetBranch("topic");
			var commit = ObjectId.fromString("a".repeat(40));
			var branches = Set.of(new ProjectScopedBranch(project, "release"), new ProjectScopedBranch(project, "topic"),
					new ProjectScopedBranch(project, "main"));
			request.setBuildCommit(commit.name(), branches);
			var source = new Build();
			source.setId(10L);
			source.setProject(project);
			source.setRequest(request);
			source.setCommitHash(commit.name());
			source.setRefName(request.getBuildRef());
			source.setContributingBranches(branches);

			var deploy = new Job();
			deploy.setName("deploy");
			if (withParameters) {
				var environment = new ChoiceParam();
				environment.setName("environment");
				deploy.setParamSpecs(List.of(environment));
				params.when(() -> ParamUtils.defineBeanClass(deploy.getParamSpecs())).thenReturn(Parameters.class);
			}
			var spec = new BuildSpec();
			spec.setJobs(List.of(deploy));
			when(project.getBuildSpec(commit)).thenReturn(spec);
			var panel = new JobListPanel("promotions", source, List.of(deploy)) {
				@Override
				protected Project getProject() {
					return project;
				}

				@Override
				protected void onRunJob(AjaxRequestTarget target) {
				}

				@Override
				protected ObjectId getSeenBranchTip(String branch) {
					return null;
				}
			};
			var builds = mock(BuildService.class);
			when(builds.load(source.getId())).thenReturn(source);
			FieldUtils.writeField(panel, "buildService", builds, true);
			var roots = new RepeatingView("roots");
			var host = new WebPage() {
				@Override
				public Markup getAssociatedMarkup() {
					return Markup.of("<html><body><div wicket:id='promotions'></div><div wicket:id='roots'></div></body></html>");
				}
			};
			host.add(panel, roots);
			security.when(() -> SecurityUtils.canRunJob(project, "deploy")).thenReturn(true);
			panel.internalInitialize();
			panel.beforeRender();
			var jobItems = (RepeatingView) panel.get("jobs:job");
			var link = (RunJobLink) jobItems.get(0).get("run");

			var jobs = mock(JobService.class);
			var user = new User();
			security.when(SecurityUtils::getUser).thenReturn(user);
			var promoted = new Build();
			promoted.setProject(project);
			promoted.setNumber(11L);
			promoted.setStatus(Build.Status.WAITING);
			when(jobs.submit(same(user), same(project), eq(commit), eq("deploy"), anyMap(),
					eq(source.getRefName()), same(request), anySet(), isNull(), anyString())).thenReturn(promoted);
			FieldUtils.writeField(link, "jobService", jobs, true);
			var commits = mock(CommitInfoService.class);
			when(commits.getDescendants(eq(project.getId()), any())).thenReturn(new HashSet<>());
			FieldUtils.writeField(link, "commitInfoService", commits, true);
			var target = mock(AjaxRequestTarget.class);
			var page = mock(BasePage.class);
			when(page.getRootComponents()).thenReturn(roots);
			when(target.getPage()).thenReturn(page);

			// Retain the SHA across retargeting so a fresh PR lookup would silently change authorization.
			request.setTargetBranch("main");
			request.setBuildCommit(commit.name(), request.getSourceAndTargetBranches());
			var executor = mock(JobExecutor.class);
			when(executor.isApplicable(argThat(it -> !"topic".equals(it.getBranch())))).thenReturn(true);
			assertFalse(link.getJobAuthorizationContext().isExecutorAuthorized(executor, "deploy"));
			link.onClick(target);
			if (withParameters) {
				var modal = (BuildOptionModalPanel) roots.iterator().next();
				request.setBuildCommit("b".repeat(40), request.getSourceAndTargetBranches());
				assertFalse(modal.getJobAuthorizationContext().isExecutorAuthorized(executor, "deploy"));
				try (var loader = mockStatic(AppLoader.class)) {
					loader.when(() -> AppLoader.getInstance(Validator.class, Shallow.class)).thenReturn(mock(Validator.class));
					tester.startComponentInPage(modal);
					tester.setFollowRedirects(false);
					tester.executeAjaxEvent(modal.get("dialog:content:form:ok"), "click");
				}
			}
			verify(jobs).submit(same(user), same(project), eq(commit), eq("deploy"), eq(Map.of()),
					eq(source.getRefName()), same(request), eq(branches), isNull(), anyString());
		} finally {
			tester.destroy();
		}
	}
}
