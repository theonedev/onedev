package io.onedev.server.web.mapper;

import org.apache.wicket.core.request.mapper.ResourceMapper;
import org.apache.wicket.markup.html.pages.BrowserInfoPage;
import org.apache.wicket.protocol.http.WebApplication;
import org.apache.wicket.request.IRequestMapper;
import org.apache.wicket.request.mapper.CompoundRequestMapper;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.web.asset.icon.IconScope;
import io.onedev.server.web.page.admin.aisetting.ChatPreserveDaysPage;
import io.onedev.server.web.page.admin.aisetting.ChatPromptsPage;
import io.onedev.server.web.page.admin.aisetting.LiteModelPage;
import io.onedev.server.web.page.admin.aisetting.DecisionModelPage;
import io.onedev.server.web.page.admin.alertsettings.AlertSettingPage;
import io.onedev.server.web.page.admin.authenticator.AuthenticatorPage;
import io.onedev.server.web.page.admin.brandingsetting.BrandingSettingPage;
import io.onedev.server.web.page.admin.buildsetting.agent.AgentBuildsPage;
import io.onedev.server.web.page.admin.buildsetting.agent.AgentListPage;
import io.onedev.server.web.page.admin.buildsetting.agent.AgentLogPage;
import io.onedev.server.web.page.admin.buildsetting.agent.AgentOverviewPage;
import io.onedev.server.web.page.admin.buildsetting.agent.AgentWorkspacesPage;
import io.onedev.server.web.page.admin.buildsetting.jobexecutor.JobExecutorsPage;
import io.onedev.server.web.page.admin.databasebackup.DatabaseBackupPage;
import io.onedev.server.web.page.admin.emailtemplates.AlertTemplatePage;
import io.onedev.server.web.page.admin.emailtemplates.BuildNotificationTemplatePage;
import io.onedev.server.web.page.admin.emailtemplates.CommitNotificationTemplatePage;
import io.onedev.server.web.page.admin.emailtemplates.EmailVerificationTemplatePage;
import io.onedev.server.web.page.admin.emailtemplates.IssueNotificationTemplatePage;
import io.onedev.server.web.page.admin.emailtemplates.IssueNotificationUnsubscribedTemplatePage;
import io.onedev.server.web.page.admin.emailtemplates.PackNotificationTemplatePage;
import io.onedev.server.web.page.admin.emailtemplates.PasswordResetTemplatePage;
import io.onedev.server.web.page.admin.emailtemplates.PullRequestNotificationTemplatePage;
import io.onedev.server.web.page.admin.emailtemplates.PullRequestNotificationUnsubscribedTemplatePage;
import io.onedev.server.web.page.admin.emailtemplates.ServiceDeskIssueOpenFailedTemplatePage;
import io.onedev.server.web.page.admin.emailtemplates.ServiceDeskIssueOpenedTemplatePage;
import io.onedev.server.web.page.admin.emailtemplates.StopwatchOverdueTemplatePage;
import io.onedev.server.web.page.admin.emailtemplates.UserInvitationTemplatePage;
import io.onedev.server.web.page.admin.emailtemplates.WorkspaceNotificationTemplatePage;
import io.onedev.server.web.page.admin.gpgsigningkey.GpgSigningKeyPage;
import io.onedev.server.web.page.admin.oauthsigningkey.OAuthSigningKeyPage;
import io.onedev.server.web.page.admin.gpgtrustedkeys.GpgTrustedKeysPage;
import io.onedev.server.web.page.admin.groovyscript.GroovyScriptListPage;
import io.onedev.server.web.page.admin.groupmanagement.GroupListPage;
import io.onedev.server.web.page.admin.groupmanagement.authorization.GroupAuthorizationsPage;
import io.onedev.server.web.page.admin.groupmanagement.create.NewGroupPage;
import io.onedev.server.web.page.admin.groupmanagement.membership.GroupMembershipsPage;
import io.onedev.server.web.page.admin.groupmanagement.profile.GroupProfilePage;
import io.onedev.server.web.page.admin.issuesetting.commitmessagefix.CommitMessageFixSettingPage;
import io.onedev.server.web.page.admin.issuesetting.defaultboard.DefaultBoardListPage;
import io.onedev.server.web.page.admin.issuesetting.externalissuepattern.ExternalIssueTransformersPage;
import io.onedev.server.web.page.admin.issuesetting.fieldspec.IssueFieldListPage;
import io.onedev.server.web.page.admin.issuesetting.integritycheck.CheckIssueIntegrityPage;
import io.onedev.server.web.page.admin.issuesetting.issuetemplate.IssueTemplateListPage;
import io.onedev.server.web.page.admin.issuesetting.linkspec.LinkSpecListPage;
import io.onedev.server.web.page.admin.issuesetting.statespec.IssueStateListPage;
import io.onedev.server.web.page.admin.issuesetting.timetracking.TimeTrackingSettingPage;
import io.onedev.server.web.page.admin.issuesetting.transitionspec.StateTransitionListPage;
import io.onedev.server.web.page.admin.labelmanagement.LabelManagementPage;
import io.onedev.server.web.page.admin.mailservice.MailConnectorPage;
import io.onedev.server.web.page.admin.performancesetting.PerformanceSettingPage;
import io.onedev.server.web.page.admin.pluginsettings.ContributedAdministrationSettingPage;
import io.onedev.server.web.page.admin.rolemanagement.NewRolePage;
import io.onedev.server.web.page.admin.rolemanagement.RoleDetailPage;
import io.onedev.server.web.page.admin.rolemanagement.RoleListPage;
import io.onedev.server.web.page.admin.securitysetting.SecuritySettingPage;
import io.onedev.server.web.page.admin.serverinformation.ServerInformationPage;
import io.onedev.server.web.page.admin.serverlog.ServerLogPage;
import io.onedev.server.web.page.admin.sshserverkey.SshServerKeyPage;
import io.onedev.server.web.page.admin.ssosetting.NewSsoProviderPage;
import io.onedev.server.web.page.admin.ssosetting.SsoProviderDetailPage;
import io.onedev.server.web.page.admin.ssosetting.SsoProviderListPage;
import io.onedev.server.web.page.admin.systemsetting.SystemSettingPage;
import io.onedev.server.web.page.admin.usermanagement.InvitationListPage;
import io.onedev.server.web.page.admin.usermanagement.NewInvitationPage;
import io.onedev.server.web.page.admin.usermanagement.NewUserPage;
import io.onedev.server.web.page.admin.usermanagement.UserListPage;
import io.onedev.server.web.page.admin.workspaceprovisioner.WorkspaceProvisionersPage;
import io.onedev.server.web.page.builds.BuildListPage;
import io.onedev.server.web.page.error.PageNotFoundErrorPage;
import io.onedev.server.web.page.help.IncompatibilitiesPage;
import io.onedev.server.web.page.help.MethodDetailPage;
import io.onedev.server.web.page.help.ResourceDetailPage;
import io.onedev.server.web.page.help.ResourceListPage;
import io.onedev.server.web.page.issues.IssueListPage;
import io.onedev.server.web.page.my.accesstoken.MyAccessTokensPage;
import io.onedev.server.web.page.my.aisetting.MyBehaviorPage;
import io.onedev.server.web.page.my.aisetting.MyEntitlementSettingPage;
import io.onedev.server.web.page.my.aisetting.MyModelSettingPage;
import io.onedev.server.web.page.my.avatar.MyAvatarPage;
import io.onedev.server.web.page.my.basicsetting.MyBasicSettingPage;
import io.onedev.server.web.page.my.emailaddresses.MyEmailAddressesPage;
import io.onedev.server.web.page.my.gpgkeys.MyGpgKeysPage;
import io.onedev.server.web.page.my.password.MyPasswordPage;
import io.onedev.server.web.page.my.profile.MyProfilePage;
import io.onedev.server.web.page.my.querywatch.MyQueryWatchesPage;
import io.onedev.server.web.page.my.sshkeys.MySshKeysPage;
import io.onedev.server.web.page.my.ssoaccounts.MySsoAccountsPage;
import io.onedev.server.web.page.my.twofactorauthentication.MyTwoFactorAuthenticationPage;
import io.onedev.server.web.page.my.workspacedata.MyWorkspaceDataPage;
import io.onedev.server.web.page.packs.PackListPage;
import io.onedev.server.web.page.project.NewProjectPage;
import io.onedev.server.web.page.project.NoProjectStoragePage;
import io.onedev.server.web.page.project.ProjectListPage;
import io.onedev.server.web.page.project.blob.ProjectBlobPage;
import io.onedev.server.web.page.project.branches.ProjectBranchesPage;
import io.onedev.server.web.page.project.builds.ProjectBuildsPage;
import io.onedev.server.web.page.project.builds.detail.BuildDefaultPage;
import io.onedev.server.web.page.project.builds.detail.InvalidBuildPage;
import io.onedev.server.web.page.project.builds.detail.artifacts.BuildArtifactsPage;
import io.onedev.server.web.page.project.builds.detail.changes.BuildChangesPage;
import io.onedev.server.web.page.project.builds.detail.issues.FixedIssuesPage;
import io.onedev.server.web.page.project.builds.detail.log.BuildStepsPage;
import io.onedev.server.web.page.project.builds.detail.pack.BuildPacksPage;
import io.onedev.server.web.page.project.builds.detail.pipeline.BuildPipelinePage;
import io.onedev.server.web.page.project.codecomments.InvalidCodeCommentPage;
import io.onedev.server.web.page.project.codecomments.ProjectCodeCommentsPage;
import io.onedev.server.web.page.project.commits.CommitDetailPage;
import io.onedev.server.web.page.project.commits.ProjectCommitsPage;
import io.onedev.server.web.page.project.compare.RevisionComparePage;
import io.onedev.server.web.page.project.imports.ProjectImportPage;
import io.onedev.server.web.page.project.issues.boards.IssueBoardsPage;
import io.onedev.server.web.page.project.issues.create.NewIssuePage;
import io.onedev.server.web.page.project.issues.detail.IssueActivitiesPage;
import io.onedev.server.web.page.project.issues.detail.IssueAuthorizationsPage;
import io.onedev.server.web.page.project.issues.detail.IssueBuildsPage;
import io.onedev.server.web.page.project.issues.detail.IssueCommitsPage;
import io.onedev.server.web.page.project.issues.detail.IssueDetailPage;
import io.onedev.server.web.page.project.issues.imports.IssueImportPage;
import io.onedev.server.web.page.project.issues.iteration.IterationBurndownPage;
import io.onedev.server.web.page.project.issues.iteration.IterationEditPage;
import io.onedev.server.web.page.project.issues.iteration.IterationIssuesPage;
import io.onedev.server.web.page.project.issues.iteration.IterationListPage;
import io.onedev.server.web.page.project.issues.iteration.NewIterationPage;
import io.onedev.server.web.page.project.issues.list.ProjectIssueListPage;
import io.onedev.server.web.page.project.overview.ProjectOverviewPage;
import io.onedev.server.web.page.project.packs.ProjectPacksPage;
import io.onedev.server.web.page.project.packs.detail.PackDetailPage;
import io.onedev.server.web.page.project.pullrequests.InvalidPullRequestPage;
import io.onedev.server.web.page.project.pullrequests.ProjectPullRequestsPage;
import io.onedev.server.web.page.project.pullrequests.create.NewPullRequestPage;
import io.onedev.server.web.page.project.pullrequests.detail.activities.PullRequestActivitiesPage;
import io.onedev.server.web.page.project.pullrequests.detail.changes.PullRequestChangesPage;
import io.onedev.server.web.page.project.pullrequests.detail.codecomments.PullRequestCodeCommentsPage;
import io.onedev.server.web.page.project.setting.ai.ProjectAiSettingPage;
import io.onedev.server.web.page.project.setting.avatar.AvatarEditPage;
import io.onedev.server.web.page.project.setting.build.BuildPreservationsPage;
import io.onedev.server.web.page.project.setting.build.DefaultFixedIssueFiltersPage;
import io.onedev.server.web.page.project.setting.build.JobPropertiesPage;
import io.onedev.server.web.page.project.setting.build.JobSecretsPage;
import io.onedev.server.web.page.project.setting.cache.CacheManagementPage;
import io.onedev.server.web.page.project.setting.code.analysis.CodeIndexingSettingPage;
import io.onedev.server.web.page.project.setting.code.branchprotection.BranchProtectionsPage;
import io.onedev.server.web.page.project.setting.code.git.GitPackConfigPage;
import io.onedev.server.web.page.project.setting.code.pullrequest.PullRequestSettingPage;
import io.onedev.server.web.page.project.setting.code.tagprotection.TagProtectionsPage;
import io.onedev.server.web.page.project.setting.general.GeneralProjectSettingPage;
import io.onedev.server.web.page.project.setting.issuesetting.IssueBranchPrefixPage;
import io.onedev.server.web.page.project.setting.issuesetting.ProjectStateTransitionListPage;
import io.onedev.server.web.page.project.setting.pluginsettings.ContributedProjectSettingPage;
import io.onedev.server.web.page.project.setting.servicedesk.ServiceDeskSettingPage;
import io.onedev.server.web.page.project.setting.webhook.WebHooksPage;
import io.onedev.server.web.page.project.setting.wiki.WikiSettingPage;
import io.onedev.server.web.page.project.setting.workspacespec.WorkspaceSpecsPage;
import io.onedev.server.web.page.project.stats.code.CodeContribsPage;
import io.onedev.server.web.page.project.tags.ProjectTagsPage;
import io.onedev.server.web.page.project.wiki.ProjectWikiPage;
import io.onedev.server.web.page.project.workspaces.ProjectWorkspacesPage;
import io.onedev.server.web.page.project.workspaces.detail.WorkspaceDefaultPage;
import io.onedev.server.web.page.project.workspaces.detail.changes.WorkspaceChangesPage;
import io.onedev.server.web.page.project.workspaces.detail.log.WorkspaceLogPage;
import io.onedev.server.web.page.project.workspaces.detail.terminal.WorkspaceTerminalPage;
import io.onedev.server.web.page.pullrequests.PullRequestListPage;
import io.onedev.server.web.page.security.CreateUserFromInvitationPage;
import io.onedev.server.web.page.security.EmailAddressVerificationPage;
import io.onedev.server.web.page.security.LoginPage;
import io.onedev.server.web.page.security.LogoutPage;
import io.onedev.server.web.page.security.OAuthCallbackPage;
import io.onedev.server.web.page.oauth.OAuthAuthorizePage;
import io.onedev.server.web.page.oauth.MyOAuthApplicationsPage;
import io.onedev.server.web.page.oauth.MyOAuthApplicationPage;
import io.onedev.server.web.page.oauth.NewMyOAuthApplicationPage;
import io.onedev.server.web.page.oauth.MyAuthorizedApplicationPage;
import io.onedev.server.web.page.oauth.MyAuthorizedApplicationsPage;
import io.onedev.server.web.page.security.PasswordResetPage;
import io.onedev.server.web.page.security.SignUpPage;
import io.onedev.server.web.page.security.SsoProcessPage;
import io.onedev.server.web.page.serverinit.ServerInitPage;
import io.onedev.server.web.page.test.TestPage;
import io.onedev.server.web.page.user.accesstoken.UserAccessTokensPage;
import io.onedev.server.web.page.user.aisetting.UserBehaviorPage;
import io.onedev.server.web.page.user.aisetting.UserEntitlementSettingPage;
import io.onedev.server.web.page.user.aisetting.UserModelSettingPage;
import io.onedev.server.web.page.user.avatar.UserAvatarPage;
import io.onedev.server.web.page.user.basicsetting.UserBasicSettingPage;
import io.onedev.server.web.page.user.emailaddresses.UserEmailAddressesPage;
import io.onedev.server.web.page.user.gpgkeys.UserGpgKeysPage;
import io.onedev.server.web.page.user.membership.UserMembershipsPage;
import io.onedev.server.web.page.user.password.UserPasswordPage;
import io.onedev.server.web.page.user.profile.UserProfilePage;
import io.onedev.server.web.page.user.querywatch.UserQueryWatchesPage;
import io.onedev.server.web.page.user.sshkeys.UserSshKeysPage;
import io.onedev.server.web.page.user.ssoaccounts.UserSsoAccountsPage;
import io.onedev.server.web.page.user.twofactorauthentication.UserTwoFactorAuthenticationPage;
import io.onedev.server.web.page.user.workspacedata.UserWorkspaceDataPage;
import io.onedev.server.web.page.workspaces.WorkspaceListPage;
import io.onedev.server.web.resource.AgentLibResourceReference;
import io.onedev.server.web.resource.AgentLogResourceReference;
import io.onedev.server.web.resource.AgentResourceReference;
import io.onedev.server.web.resource.ArchiveResourceReference;
import io.onedev.server.web.resource.ArtifactResourceReference;
import io.onedev.server.web.resource.AttachmentResourceReference;
import io.onedev.server.web.resource.BuildLogResourceReference;
import io.onedev.server.web.resource.PatchResourceReference;
import io.onedev.server.web.resource.RawBlobResourceReference;
import io.onedev.server.web.resource.ServerLogResourceReference;
import io.onedev.server.web.resource.SiteFileResourceReference;
import io.onedev.server.web.resource.SpriteResourceReference;

public class BaseUrlMapper extends CompoundRequestMapper {

	@Override
	public CompoundRequestMapper add(IRequestMapper mapper) {
		if (mapper instanceof ResourceMapper && !(mapper instanceof BaseResourceMapper))
			throw new ExplicitException("Base resource mapper should be used");
		return super.add(mapper);
	}

	public BaseUrlMapper(WebApplication app) {
		add(new BasePageMapper("~init", ServerInitPage.class));
		add(new BasePageMapper("~loading", BrowserInfoPage.class));
		addProjectPages();
		add(new BasePageMapper("~issues", IssueListPage.class));
		add(new BasePageMapper("~pulls", PullRequestListPage.class));
		add(new BasePageMapper("~builds", BuildListPage.class));
		add(new BasePageMapper("~packages", PackListPage.class));
		add(new BasePageMapper("~workspaces", WorkspaceListPage.class));
		addAdministrationPages();
		addUserPages();
		addMyPages();
		addSecurityPages();
		addResources();
		addHelpPages();
		addErrorPages();
		add(new BasePageMapper("~test", TestPage.class));
	}

	private void addHelpPages() {
		add(new BasePageMapper("~help/incompatibilities", IncompatibilitiesPage.class));
		add(new BasePageMapper("~help/api", ResourceListPage.class));
		add(new BasePageMapper("~help/api/${resource}", ResourceDetailPage.class));
		add(new BasePageMapper("~help/api/${resource}/${method}", MethodDetailPage.class));
	}
	
	private void addMyPages() {
		add(new BasePageMapper("~my", MyProfilePage.class));
		add(new BasePageMapper("~my/basic-setting", MyBasicSettingPage.class));
		add(new BasePageMapper("~my/email-addresses", MyEmailAddressesPage.class));
		add(new BasePageMapper("~my/avatar", MyAvatarPage.class));
		add(new BasePageMapper("~my/password", MyPasswordPage.class));
		add(new BasePageMapper("~my/ai-model-setting", MyModelSettingPage.class));
		add(new BasePageMapper("~my/ai-behavior", MyBehaviorPage.class));
		add(new BasePageMapper("~my/ai-entitlement-setting", MyEntitlementSettingPage.class));
		add(new BasePageMapper("~my/ssh-keys", MySshKeysPage.class));
		add(new BasePageMapper("~my/gpg-keys", MyGpgKeysPage.class));
		add(new BasePageMapper("~my/access-tokens", MyAccessTokensPage.class));
		add(new BasePageMapper("~my/oauth-applications", MyOAuthApplicationsPage.class));
		add(new BasePageMapper("~my/oauth-applications/new", NewMyOAuthApplicationPage.class));
		add(new BasePageMapper("~my/oauth-applications/${application}", MyOAuthApplicationPage.class));
		add(new BasePageMapper("~my/authorized-applications", MyAuthorizedApplicationsPage.class));
		add(new BasePageMapper("~my/authorized-applications/${application}", MyAuthorizedApplicationPage.class));
		add(new BasePageMapper("~oauth/authorize", OAuthAuthorizePage.class));
		add(new BasePageMapper("~my/two-factor-authentication", MyTwoFactorAuthenticationPage.class));
		add(new BasePageMapper("~my/sso-accounts", MySsoAccountsPage.class));
		add(new BasePageMapper("~my/query-watches/#{tab}", MyQueryWatchesPage.class));
		add(new BasePageMapper("~my/workspace-data", MyWorkspaceDataPage.class));
	}

	private void addResources() {
		add(new BaseResourceMapper("~downloads/server-log", new ServerLogResourceReference()));
		add(new BaseResourceMapper("~downloads/agent-logs/${agent}", new AgentLogResourceReference()));
		add(new BaseResourceMapper("~downloads/agent.zip", new AgentResourceReference()));
		add(new BaseResourceMapper("~downloads/agent.tar.gz", new AgentResourceReference()));
		add(new BaseResourceMapper("~downloads/agent-lib", new AgentLibResourceReference()));
		add(new BaseResourceMapper("~downloads/projects/${project}/builds/${build}/log", 
				new BuildLogResourceReference()));
		add(new BaseResourceMapper("~downloads/projects/${project}/archives", new ArchiveResourceReference()));
		
		add(new ProjectResourceMapper("${project}/~raw", new RawBlobResourceReference()));
		add(new ProjectResourceMapper("${project}/~sites/${site}", new SiteFileResourceReference()));
		
		// Change AttachmentResource.authorizeGroup accordingly if change attachment url here
		add(new BaseResourceMapper("~downloads/projects/${project}/attachments/${attachment-group}/${attachment}", 
				new AttachmentResourceReference()));		
		add(new BaseResourceMapper("~downloads/projects/${project}/builds/${build}/artifacts", 
				new ArtifactResourceReference()));
		add(new BaseResourceMapper("~downloads/projects/${project}/patch", 
				new PatchResourceReference()));
		
		add(new BaseResourceMapper(SpriteResourceReference.DEFAULT_MOUNT_PATH, 
				new SpriteResourceReference(IconScope.class)));
	}
	
	private void addErrorPages() {
		add(new BasePageMapper("/~errors/404", PageNotFoundErrorPage.class));
	}
	
	private void addSecurityPages() {
		add(new BasePageMapper("~login", LoginPage.class));
		add(new BasePageMapper("~logout", LogoutPage.class));
		add(new BasePageMapper("~signup", SignUpPage.class));
		add(new BasePageMapper("~reset-password/#{passwordResetCode}", PasswordResetPage.class));
		add(new BasePageMapper("~verify-email-address/${emailAddress}/${verificationCode}", 
				EmailAddressVerificationPage.class));
		add(new BasePageMapper("~create-user-from-invitation/${emailAddress}/${invitationCode}", 
				CreateUserFromInvitationPage.class));
		add(new BasePageMapper(SsoProcessPage.MOUNT_PATH + "/${stage}/${provider}", SsoProcessPage.class));
		add(new BasePageMapper(OAuthCallbackPage.MOUNT_PATH, OAuthCallbackPage.class));
	}
 	
	private void addUserPages() {
		add(new BasePageMapper("~users/${user}", UserProfilePage.class));
		add(new BasePageMapper("~users/${user}/basic-setting", UserBasicSettingPage.class));
		add(new BasePageMapper("~users/${user}/email-setting", UserEmailAddressesPage.class));
		add(new BasePageMapper("~users/${user}/groups", UserMembershipsPage.class));
		add(new BasePageMapper("~users/${user}/authorizations", 
				io.onedev.server.web.page.user.authorization.UserAuthorizationsPage.class));
		add(new BasePageMapper("~users/${user}/avatar", UserAvatarPage.class));
		add(new BasePageMapper("~users/${user}/password", UserPasswordPage.class));
		add(new BasePageMapper("~users/${user}/ai-model-setting", UserModelSettingPage.class));
		add(new BasePageMapper("~users/${user}/ai-behavior", UserBehaviorPage.class));
		add(new BasePageMapper("~users/${user}/ai-entitlement-setting", UserEntitlementSettingPage.class));
		add(new BasePageMapper("~users/${user}/ssh-keys", UserSshKeysPage.class));
		add(new BasePageMapper("~users/${user}/gpg-keys", UserGpgKeysPage.class));
		add(new BasePageMapper("~users/${user}/access-tokens", UserAccessTokensPage.class));
		add(new BasePageMapper("~users/${user}/two-factor-authentication", UserTwoFactorAuthenticationPage.class));
		add(new BasePageMapper("~users/${user}/sso-accounts", UserSsoAccountsPage.class));
		add(new BasePageMapper("~users/${user}/query-watches/#{tab}", UserQueryWatchesPage.class));
		add(new BasePageMapper("~users/${user}/workspace-data", UserWorkspaceDataPage.class));
	}

	private void addAdministrationPages() {
		add(new ProjectDefaultsMapper("general", GeneralProjectSettingPage.class));
		add(new ProjectDefaultsMapper("user-authorizations", io.onedev.server.web.page.project.setting.authorization.UserAuthorizationsPage.class));
		add(new ProjectDefaultsMapper("group-authorizations", io.onedev.server.web.page.project.setting.authorization.GroupAuthorizationsPage.class));
		add(new ProjectDefaultsMapper("code/branch-protection", BranchProtectionsPage.class));
		add(new ProjectDefaultsMapper("code/tag-protection", TagProtectionsPage.class));
		add(new ProjectDefaultsMapper("code/indexing", CodeIndexingSettingPage.class));
		add(new ProjectDefaultsMapper("pull-request", PullRequestSettingPage.class));
		add(new ProjectDefaultsMapper("issue/branch-prefix", IssueBranchPrefixPage.class));
		add(new ProjectDefaultsMapper("build/job-secrets", JobSecretsPage.class));
		add(new ProjectDefaultsMapper("build/job-properties", JobPropertiesPage.class));
		add(new ProjectDefaultsMapper("build/build-preserve-rules", BuildPreservationsPage.class));
		add(new ProjectDefaultsMapper("build/default-fixed-issue-filters", DefaultFixedIssueFiltersPage.class));
		add(new ProjectDefaultsMapper("cache-management", CacheManagementPage.class));
		add(new ProjectDefaultsMapper("workspace-spec", WorkspaceSpecsPage.class));
		add(new ProjectDefaultsMapper("wiki", WikiSettingPage.class));
		add(new ProjectDefaultsMapper("web-hooks", WebHooksPage.class));
		add(new ProjectDefaultsMapper("ai", ProjectAiSettingPage.class));
		add(new ProjectDefaultsMapper("${" + ContributedProjectSettingPage.PARAM_SETTING + "}",
				ContributedProjectSettingPage.class));

		add(new BasePageMapper("~administration/settings/system", SystemSettingPage.class));
		add(new BasePageMapper("~administration/settings/security", SecuritySettingPage.class));
		add(new BasePageMapper("~administration/users", UserListPage.class));
		add(new BasePageMapper("~administration/users/new", NewUserPage.class));
		add(new BasePageMapper("~administration/invitations", InvitationListPage.class));
		add(new BasePageMapper("~administration/invitations/new", NewInvitationPage.class));
		
		add(new BasePageMapper("~administration/roles", RoleListPage.class));
		add(new BasePageMapper("~administration/roles/new", NewRolePage.class));
		add(new BasePageMapper("~administration/roles/${role}", RoleDetailPage.class));
		
		add(new BasePageMapper("~administration/groups", GroupListPage.class));
		add(new BasePageMapper("~administration/groups/new", NewGroupPage.class));
		add(new BasePageMapper("~administration/groups/${group}", GroupProfilePage.class));
		add(new BasePageMapper("~administration/groups/${group}/members", GroupMembershipsPage.class));
		add(new BasePageMapper("~administration/groups/${group}/authorizations", GroupAuthorizationsPage.class));
		
		add(new BasePageMapper("~administration/settings/mail-service", MailConnectorPage.class));
		add(new BasePageMapper("~administration/settings/service-desk-setting", 
				io.onedev.server.web.page.admin.servicedesk.ServiceDeskSettingPage.class));
		add(new BasePageMapper("~administration/settings/email-templates/issue-notification", 
				IssueNotificationTemplatePage.class));
		add(new BasePageMapper("~administration/settings/email-templates/pull-request-notification", 
				PullRequestNotificationTemplatePage.class));
		add(new BasePageMapper("~administration/settings/email-templates/build-notification",
				BuildNotificationTemplatePage.class));
		add(new BasePageMapper("~administration/settings/email-templates/pack-notification",
				PackNotificationTemplatePage.class));
		add(new BasePageMapper("~administration/settings/email-templates/workspace-notification",
				WorkspaceNotificationTemplatePage.class));
		add(new BasePageMapper("~administration/settings/email-templates/commit-notification",
				CommitNotificationTemplatePage.class));
		add(new BasePageMapper("~administration/settings/email-templates/issue-notification-unsubscribed",
				IssueNotificationUnsubscribedTemplatePage.class));
		add(new BasePageMapper("~administration/settings/email-templates/pull-request-notification-unsubscribed",
				PullRequestNotificationUnsubscribedTemplatePage.class));
		add(new BasePageMapper("~administration/settings/email-templates/service-desk-issue-opened",
				ServiceDeskIssueOpenedTemplatePage.class));
		add(new BasePageMapper("~administration/settings/email-templates/service-desk-issue-open-failed",
				ServiceDeskIssueOpenFailedTemplatePage.class));
		add(new BasePageMapper("~administration/settings/email-templates/user-invitation",
				UserInvitationTemplatePage.class));
		add(new BasePageMapper("~administration/settings/email-templates/email-verification",
				EmailVerificationTemplatePage.class));
		add(new BasePageMapper("~administration/settings/email-templates/password-reset",
				PasswordResetTemplatePage.class));
		add(new BasePageMapper("~administration/settings/email-templates/stopwatch-overdue",
				StopwatchOverdueTemplatePage.class));
		add(new BasePageMapper("~administration/settings/email-templates/alert",
				AlertTemplatePage.class));
		
		add(new BasePageMapper("~administration/labels", LabelManagementPage.class));
		add(new BasePageMapper("~administration/settings/alert", AlertSettingPage.class));
		add(new BasePageMapper("~administration/settings/performance", PerformanceSettingPage.class));
		add(new BasePageMapper("~administration/settings/lite-ai-model", LiteModelPage.class));
		add(new BasePageMapper("~administration/settings/jev", DecisionModelPage.class));
		add(new BasePageMapper("~administration/settings/decision-model", DecisionModelPage.class));
		add(new BasePageMapper("~administration/settings/chat-prompts", ChatPromptsPage.class));
		add(new BasePageMapper("~administration/settings/chat-preserve-days", ChatPreserveDaysPage.class));
		add(new BasePageMapper("~administration/settings/backup", DatabaseBackupPage.class));
		add(new BasePageMapper("~administration/settings/authenticator", AuthenticatorPage.class));
		add(new BasePageMapper("~administration/settings/sso-providers", SsoProviderListPage.class));
		add(new BasePageMapper("~administration/settings/sso-providers/new", NewSsoProviderPage.class));
		add(new BasePageMapper("~administration/settings/sso-providers/${provider}", SsoProviderDetailPage.class));
		add(new BasePageMapper("~administration/settings/ssh-server-key", SshServerKeyPage.class));
 		add(new BasePageMapper("~administration/settings/gpg-signing-key", GpgSigningKeyPage.class));
		add(new BasePageMapper("~administration/settings/oauth-signing-key", OAuthSigningKeyPage.class));
 		add(new BasePageMapper("~administration/settings/gpg-trusted-keys", GpgTrustedKeysPage.class));

		add(new BasePageMapper("~administration/agents", AgentListPage.class));
		add(new BasePageMapper("~administration/agents/${agent}", AgentOverviewPage.class));
		add(new BasePageMapper("~administration/agents/${agent}/builds", AgentBuildsPage.class));
		add(new BasePageMapper("~administration/agents/${agent}/workspaces", AgentWorkspacesPage.class));
		add(new BasePageMapper("~administration/agents/${agent}/log", AgentLogPage.class));
		add(new BasePageMapper("~administration/settings/job-executors", JobExecutorsPage.class));
		add(new BasePageMapper("~administration/settings/workspace-provisioners", WorkspaceProvisionersPage.class));
		add(new BasePageMapper("~administration/settings/groovy-scripts", GroovyScriptListPage.class));

		add(new BasePageMapper("~administration/settings/issue-fields", IssueFieldListPage.class));
		add(new BasePageMapper("~administration/settings/issue-states", IssueStateListPage.class));
		add(new BasePageMapper("~administration/settings/state-transitions", StateTransitionListPage.class));
		add(new BasePageMapper("~administration/settings/issue-boards", DefaultBoardListPage.class));
		add(new BasePageMapper("~administration/settings/issue-links", LinkSpecListPage.class));
		add(new BasePageMapper("~administration/settings/time-tracking", TimeTrackingSettingPage.class));
		add(new BasePageMapper("~administration/settings/issue-templates", IssueTemplateListPage.class));
		add(new BasePageMapper("~administration/settings/commit-message-fix", CommitMessageFixSettingPage.class));
		add(new BasePageMapper("~administration/settings/external-issue-transformers", ExternalIssueTransformersPage.class));
		add(new BasePageMapper("~administration/settings/check-issue-integrity", CheckIssueIntegrityPage.class));
		
		add(new BasePageMapper("~administration/settings/branding", BrandingSettingPage.class));
		
		add(new BasePageMapper("~administration/settings/${" + ContributedAdministrationSettingPage.PARAM_SETTING + "}", 
				ContributedAdministrationSettingPage.class));
		
		add(new BasePageMapper("~administration/server-log/#{" + ServerLogPage.PARAM_SERVER + "}", ServerLogPage.class));
		add(new BasePageMapper("~administration/server-information/#{" + ServerInformationPage.PARAM_SERVER + "}", ServerInformationPage.class));
	}
	
	private void addProjectPages() {
		add(new BasePageMapper("~projects", ProjectListPage.class));
		add(new BasePageMapper("~projects/new", NewProjectPage.class));
		add(new BasePageMapper("~projects/import/${importer}", ProjectImportPage.class));
		
		add(new ProjectPageMapper("${project}", ProjectOverviewPage.class));

		add(new ProjectPageMapper("${project}/~wiki", ProjectWikiPage.class));
		add(new ProjectPageMapper("${project}/~settings/wiki", WikiSettingPage.class));
		add(new ProjectPageMapper("${project}/~files", ProjectBlobPage.class));
		add(new ProjectPageMapper("${project}/~commits", ProjectCommitsPage.class));
		add(new ProjectPageMapper("${project}/~commits/${commit}", CommitDetailPage.class));
		add(new ProjectPageMapper("${project}/~compare", RevisionComparePage.class));
		add(new ProjectPageMapper("${project}/~stats/code/contribs", CodeContribsPage.class));

		add(new ProjectPageMapper("${project}/~branches", ProjectBranchesPage.class));
		add(new ProjectPageMapper("${project}/~tags", ProjectTagsPage.class));
		add(new ProjectPageMapper("${project}/~code-comments", ProjectCodeCommentsPage.class));
		add(new ProjectPageMapper("${project}/~code-comments/${code-comment}/invalid", InvalidCodeCommentPage.class));

		add(new ProjectPageMapper("${project}/~pulls", ProjectPullRequestsPage.class));
		add(new ProjectPageMapper("${project}/~pulls/new", NewPullRequestPage.class));
		add(new ProjectPageMapper("${project}/~pulls/${request}", PullRequestActivitiesPage.class));
		add(new ProjectPageMapper("${project}/~pulls/${request}/code-comments", PullRequestCodeCommentsPage.class));
		add(new ProjectPageMapper("${project}/~pulls/${request}/changes", PullRequestChangesPage.class));
		add(new ProjectPageMapper("${project}/~pulls/${request}/invalid", InvalidPullRequestPage.class));

		add(new ProjectPageMapper("${project}/~boards", IssueBoardsPage.class));
		add(new ProjectPageMapper("${project}/~boards/${board}", IssueBoardsPage.class));
		add(new ProjectPageMapper("${project}/~issues", ProjectIssueListPage.class));
		add(new ProjectPageMapper("${project}/~issues/${issue}", IssueDetailPage.class));
		add(new ProjectPageMapper("${project}/~issues/${issue}", IssueActivitiesPage.class));
		add(new ProjectPageMapper("${project}/~issues/${issue}/commits", IssueCommitsPage.class));
		add(new ProjectPageMapper("${project}/~issues/${issue}/builds", IssueBuildsPage.class));
		add(new ProjectPageMapper("${project}/~issues/${issue}/authorizations", IssueAuthorizationsPage.class));
		add(new ProjectPageMapper("${project}/~issues/new", NewIssuePage.class));
		add(new ProjectPageMapper("${project}/~issues/import/${importer}", IssueImportPage.class));
		add(new ProjectPageMapper("${project}/~iterations", IterationListPage.class));
		add(new ProjectPageMapper("${project}/~iterations/${iteration}", IterationIssuesPage.class));
		add(new ProjectPageMapper("${project}/~iterations/${iteration}/burndown", IterationBurndownPage.class));
		add(new ProjectPageMapper("${project}/~iterations/${iteration}/edit", IterationEditPage.class));
		add(new ProjectPageMapper("${project}/~iterations/new", NewIterationPage.class));
		
		add(new ProjectPageMapper("${project}/~builds", ProjectBuildsPage.class));
		add(new ProjectPageMapper("${project}/~builds/${build}", BuildDefaultPage.class));
		add(new ProjectPageMapper("${project}/~builds/${build}/pipeline", BuildPipelinePage.class));
		add(new ProjectPageMapper("${project}/~builds/${build}/steps", BuildStepsPage.class));
		add(new ProjectPageMapper("${project}/~builds/${build}/changes", BuildChangesPage.class));
		add(new ProjectPageMapper("${project}/~builds/${build}/fixed-issues", FixedIssuesPage.class));
		add(new ProjectPageMapper("${project}/~builds/${build}/artifacts", BuildArtifactsPage.class));
		add(new ProjectPageMapper("${project}/~builds/${build}/packages/${type}", BuildPacksPage.class));
		add(new ProjectPageMapper("${project}/~builds/${build}/invalid", InvalidBuildPage.class));

		add(new ProjectPageMapper("${project}/~packages", ProjectPacksPage.class));
		add(new ProjectPageMapper("${project}/~packages/${pack}", PackDetailPage.class));

		add(new ProjectPageMapper("${project}/~workspaces", ProjectWorkspacesPage.class));
		add(new ProjectPageMapper("${project}/~workspaces/${workspace}", WorkspaceDefaultPage.class));
		add(new ProjectPageMapper("${project}/~workspaces/${workspace}/terminals/${shell}", WorkspaceTerminalPage.class));
		add(new ProjectPageMapper("${project}/~workspaces/${workspace}/changes", WorkspaceChangesPage.class));
		add(new ProjectPageMapper("${project}/~workspaces/${workspace}/log", WorkspaceLogPage.class));
		
		add(new ProjectPageMapper("${project}/~settings/general", GeneralProjectSettingPage.class));
		add(new ProjectPageMapper("${project}/~settings/user-authorizations", io.onedev.server.web.page.project.setting.authorization.UserAuthorizationsPage.class));
		add(new ProjectPageMapper("${project}/~settings/group-authorizations", io.onedev.server.web.page.project.setting.authorization.GroupAuthorizationsPage.class));
		add(new ProjectPageMapper("${project}/~settings/avatar-edit", AvatarEditPage.class));
		add(new ProjectPageMapper("${project}/~settings/branch-protection", BranchProtectionsPage.class));
		add(new ProjectPageMapper("${project}/~settings/tag-protection", TagProtectionsPage.class));
		add(new ProjectPageMapper("${project}/~settings/code-analysis", CodeIndexingSettingPage.class));
		add(new ProjectPageMapper("${project}/~settings/git-pack-config", GitPackConfigPage.class));
		add(new ProjectPageMapper("${project}/~settings/pull-request", PullRequestSettingPage.class));
		add(new ProjectPageMapper("${project}/~settings/build/job-secrets", JobSecretsPage.class));
		add(new ProjectPageMapper("${project}/~settings/build/job-properties", JobPropertiesPage.class));
		add(new ProjectPageMapper("${project}/~settings/build/build-preserve-rules", BuildPreservationsPage.class));
		add(new ProjectPageMapper("${project}/~settings/build/default-fixed-issues-filter", DefaultFixedIssueFiltersPage.class));
		add(new ProjectPageMapper("${project}/~settings/build/cache-management", CacheManagementPage.class));
		add(new ProjectPageMapper("${project}/~settings/issue/state-transitions", ProjectStateTransitionListPage.class));
		add(new ProjectPageMapper("${project}/~settings/issue/branch-prefix", IssueBranchPrefixPage.class));
		add(new ProjectPageMapper("${project}/~settings/service-desk", ServiceDeskSettingPage.class));
		add(new ProjectPageMapper("${project}/~settings/web-hooks", WebHooksPage.class));
		add(new ProjectPageMapper("${project}/~settings/ai", ProjectAiSettingPage.class));
		add(new ProjectPageMapper("${project}/~settings/workspace-spec", WorkspaceSpecsPage.class));
		add(new ProjectPageMapper("${project}/~settings/${" + ContributedProjectSettingPage.PARAM_SETTING + "}", 
				ContributedProjectSettingPage.class));
		add(new ProjectPageMapper("${project}/~no-storage", NoProjectStoragePage.class));
		
	}

}
