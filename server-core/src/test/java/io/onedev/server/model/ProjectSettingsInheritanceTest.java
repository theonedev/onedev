package io.onedev.server.model;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jgit.lib.ObjectId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import io.onedev.server.OneDev;
import io.onedev.server.job.JobAuthorizationContext;
import io.onedev.server.model.support.build.BuildPreservation;
import io.onedev.server.model.support.build.DefaultFixedIssueFilter;
import io.onedev.server.model.support.build.JobProperty;
import io.onedev.server.model.support.build.JobSecret;
import io.onedev.server.model.support.build.ProjectBuildSetting;
import io.onedev.server.model.support.code.BranchProtection;
import io.onedev.server.model.support.code.TagProtection;
import io.onedev.server.model.support.pullrequest.MergeStrategy;
import io.onedev.server.model.support.WebHook;
import io.onedev.server.model.support.wiki.SpecifiedPath;
import io.onedev.server.model.support.workspace.spec.WorkspaceSpec;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.UserService;

public class ProjectSettingsInheritanceTest {

	private MockedStatic<OneDev> oneDev;
	private Project root;
	private Project child;

	@BeforeEach
	void setUp() {
		oneDev = mockStatic(OneDev.class);
		root = project(1L, "root");
		child = project(2L, "child");
		child.setParent(root);
	}

	@AfterEach
	void tearDown() {
		oneDev.close();
	}

	private Project project(Long id, String name) {
		var project = new Project();
		project.setId(id);
		project.setName(name);
		return project;
	}

	@Test
	void childInheritsScalarSettingsAndCanOverrideThem() {
		root.getCodeIndexingSetting().setAnalyzeFiles("**.java");
		root.getCodeIndexingSetting().setRequireLoginForAutoIndexing(true);
		root.getAiSetting().setExcludedReviewFiles("vendor/**");
		root.getIssueSetting().setBranchPrefix("issue-");
		root.getBuildSetting().setCachePreserveDays(30);
		root.getPullRequestSetting().setDefaultMergeStrategy(MergeStrategy.SQUASH_SOURCE_BRANCH_COMMITS);
		root.getPullRequestSetting().setDeleteSourceBranchAfterMerge(true);
		var folder = new SpecifiedPath();
		folder.setPath("docs");
		root.getWikiSetting().setFolder(folder);
		for (var project : List.of(root, child)) {
			assertEquals("**.java", project.findCodeAnalysisFiles());
			assertTrue(project.findRequireLoginForAutoIndexing());
			assertEquals("vendor/**", project.findExcludedAiReviewFiles());
			assertEquals("issue-", project.findIssueBranchPrefix());
			assertEquals(30, project.getHierarchyCachePreserveDays());
			assertEquals(MergeStrategy.SQUASH_SOURCE_BRANCH_COMMITS, project.findDefaultPullRequestMergeStrategy());
			assertTrue(project.findDeleteBranchAfterPullRequestMerge());
			assertSame(folder, project.getWikiFolder());
		}
		root.getCodeIndexingSetting().setAnalyzeFiles("**.go");
		root.getCodeIndexingSetting().setRequireLoginForAutoIndexing(false);
		root.getAiSetting().setExcludedReviewFiles("generated/**");
		root.getIssueSetting().setBranchPrefix("ticket-");
		root.getBuildSetting().setCachePreserveDays(10);
		root.getPullRequestSetting().setDefaultMergeStrategy(MergeStrategy.CREATE_MERGE_COMMIT);
		root.getPullRequestSetting().setDeleteSourceBranchAfterMerge(false);
		var rootFolder = new SpecifiedPath();
		root.getWikiSetting().setFolder(rootFolder);
		assertEquals("**.go", child.findCodeAnalysisFiles());
		assertFalse(child.findRequireLoginForAutoIndexing());
		assertEquals("generated/**", child.findExcludedAiReviewFiles());
		assertEquals("ticket-", child.findIssueBranchPrefix());
		assertEquals(10, child.getHierarchyCachePreserveDays());
		assertEquals(MergeStrategy.CREATE_MERGE_COMMIT, child.findDefaultPullRequestMergeStrategy());
		assertFalse(child.findDeleteBranchAfterPullRequestMerge());
		assertSame(rootFolder, child.getWikiFolder());
		child.getIssueSetting().setBranchPrefix("child-");
		assertEquals("child-", child.findIssueBranchPrefix());
	}

	@Test
	void unsetSettingsUseBuiltInFallbacks() {
		assertEquals("**", child.findCodeAnalysisFiles());
		assertFalse(child.findRequireLoginForAutoIndexing());
		assertNull(child.findExcludedAiReviewFiles());
		assertNull(child.findIssueBranchPrefix());
		assertEquals(ProjectBuildSetting.DEFAULT_CACHE_PRESERVE_DAYS, child.getHierarchyCachePreserveDays());
		assertEquals(MergeStrategy.CREATE_MERGE_COMMIT, child.findDefaultPullRequestMergeStrategy());
		assertFalse(child.findDeleteBranchAfterPullRequestMerge());
		assertEquals("wiki", child.getWikiFolder().getPath());
		assertTrue(child.findDefaultPullRequestAssignees().isEmpty());
	}

	@Test
	void additiveSettingsKeepChildBeforeParent() {
		var rootBranch = new BranchProtection();
		var childBranch = new BranchProtection();
		root.getBranchProtections().add(rootBranch);
		child.getBranchProtections().add(childBranch);
		var tag = new TagProtection();
		var filter = new DefaultFixedIssueFilter();
		var preservation = new BuildPreservation();
		var hook = new WebHook();
		root.getTagProtections().add(tag);
		root.getBuildSetting().getDefaultFixedIssueFilters().add(filter);
		root.getBuildSetting().getBuildPreservations().add(preservation);
		root.getWebHooks().add(hook);
		assertEquals(List.of(childBranch, rootBranch), child.getHierarchyBranchProtections());
		assertEquals(List.of(tag), child.getHierarchyTagProtections());
		assertEquals(List.of(filter), child.getHierarchyDefaultFixedIssueFilters());
		assertEquals(List.of(preservation), child.getHierarchyBuildPreservations());
		assertEquals(List.of(hook), child.getHierarchyWebHooks());
	}

	@Test
	void jobSecretsUseTheFirstAuthorizedMatchAcrossProjectAndGlobalSettings() {
		var globalSecret = secret("global", "release/**");
		var rootSecret = secret("root", "release/1.*");
		var childSecret = secret("child", "release/1.0");
		var settings = mock(SettingService.class);
		oneDev.when(() -> OneDev.getInstance(SettingService.class)).thenReturn(settings);
		when(settings.getJobSecrets()).thenReturn(List.of(globalSecret));
		root.getBuildSetting().getJobSecrets().add(rootSecret);
		child.getBuildSetting().getJobSecrets().add(childSecret);

		assertEquals(List.of(globalSecret), project(3L, "other-root").getHierarchyJobSecrets());
		assertEquals(List.of(rootSecret, globalSecret), root.getHierarchyJobSecrets());
		assertEquals(List.of(childSecret, rootSecret, globalSecret), child.getHierarchyJobSecrets());

		var request = new PullRequest();
		request.setSourceProject(child);
		request.setTargetProject(child);
		request.setSourceBranch("release/1.0");
		var context = new JobAuthorizationContext(child, (ObjectId)null, request);
		request.setTargetBranch("release/1.0");
		assertEquals("child", context.getSecretValue("token"));
		request.setTargetBranch("release/1.1");
		assertEquals("root", context.getSecretValue("token"));
		request.setTargetBranch("release/2.0");
		assertEquals("global", context.getSecretValue("token"));
		request.setTargetBranch("feature");
		assertThrows(io.onedev.commons.utils.ExplicitException.class, () -> context.getSecretValue("token"));
	}

	private JobSecret secret(String value, String branch) {
		var secret = new JobSecret();
		secret.setName("token");
		secret.setValue(value);
		secret.setAuthorization("on branch \"" + branch + "\"");
		return secret;
	}

	@Test
	void namedSettingsOverrideParentByName() {
		var defaultProperty = new JobProperty();
		defaultProperty.setName("image");
		var childProperty = new JobProperty();
		childProperty.setName("image");
		root.getBuildSetting().getJobProperties().add(defaultProperty);
		assertEquals(List.of(defaultProperty), root.getHierarchyJobProperties());
		child.getBuildSetting().getJobProperties().add(childProperty);
		assertEquals(List.of(childProperty), child.getHierarchyJobProperties());
		var defaultSpec = new WorkspaceSpec();
		defaultSpec.setName("dev");
		var childSpec = new WorkspaceSpec();
		childSpec.setName("dev");
		var extraSpec = new WorkspaceSpec();
		extraSpec.setName("extra");
		root.getWorkspaceSpecs().add(defaultSpec);
		root.getWorkspaceSpecs().add(extraSpec);
		child.getWorkspaceSpecs().add(childSpec);
		assertEquals(List.of(childSpec, extraSpec), child.getHierarchyWorkspaceSpecs());
	}

	@Test
	void defaultAssigneesAreCheckedAgainstTheTargetProject() {
		var users = mock(UserService.class);
		var user = mock(User.class);
		oneDev.when(() -> OneDev.getInstance(UserService.class)).thenReturn(users);
		when(users.findByName("reviewer")).thenReturn(user);
		root.getPullRequestSetting().setDefaultAssignees(new ArrayList<>(List.of("reviewer")));
		try (var security = mockStatic(SecurityUtils.class)) {
			security.when(() -> SecurityUtils.canWriteCode(user.asSubject(), child)).thenReturn(true);
			assertEquals(List.of(user), child.findDefaultPullRequestAssignees());
			security.when(() -> SecurityUtils.canWriteCode(user.asSubject(), child)).thenReturn(false);
			assertThrows(io.onedev.commons.utils.ExplicitException.class, child::findDefaultPullRequestAssignees);
		}
	}
}
