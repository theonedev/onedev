package io.onedev.server.notification;

import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.mail.internet.InternetAddress;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.authz.Permission;
import org.apache.shiro.subject.Subject;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.server.OneDev;
import io.onedev.server.event.project.RefUpdated;
import io.onedev.server.event.project.build.BuildFinished;
import io.onedev.server.event.project.issue.IssueChanged;
import io.onedev.server.event.project.issue.IssuesMoved;
import io.onedev.server.event.project.pack.PackPublished;
import io.onedev.server.mail.MailService;
import io.onedev.server.model.*;
import io.onedev.server.model.support.NamedCommitQuery;
import io.onedev.server.model.support.administration.emailtemplates.EmailTemplates;
import io.onedev.server.model.support.build.NamedBuildQuery;
import io.onedev.server.model.support.issue.changedata.IssueStateChangeData;
import io.onedev.server.model.support.pack.NamedPackQuery;
import io.onedev.server.oem.OemUtils;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.security.permission.*;
import io.onedev.server.service.*;
import io.onedev.server.util.commenttext.MarkdownText;
import io.onedev.server.xodus.VisitInfoService;

class EntityNotificationPermissionTest {

	private final MailService mail = mock(MailService.class);
	private final EmailAddressService emails = mock(EmailAddressService.class);
	private final UserService users = mock(UserService.class);
	private final UrlService urls = mock(UrlService.class);
	private final Project project = mock(Project.class);
	private MockedStatic<OneDev> app;
	private MockedStatic<OemUtils> oem;

	@BeforeEach
	void setUp() {
		app = mockStatic(OneDev.class);
		app.when(() -> OneDev.getInstance(ObjectMapper.class)).thenReturn(new ObjectMapper());
		oem = mockStatic(OemUtils.class);
		oem.when(OemUtils::getProductName).thenReturn("OneDev");
		var settings = mock(SettingService.class, RETURNS_DEEP_STUBS);
		when(settings.getEmailTemplates()).thenReturn(new EmailTemplates());
		when(settings.getSystemSetting().getNoreplyEmailDomain()).thenReturn("noreply.example.org");
		app.when(() -> OneDev.getInstance(SettingService.class)).thenReturn(settings);
		app.when(() -> OneDev.getInstance(MailService.class)).thenReturn(mail);
		when(project.getPath()).thenReturn("team/app");
	}

	@AfterEach
	void tearDown() {
		oem.close();
		app.close();
	}

	private User recipient(String name, Class<?>... grants) {
		var user = mock(User.class, RETURNS_DEEP_STUBS);
		when(user.getName()).thenReturn(name);
		var address = new EmailAddress();
		address.setOwner(user);
		address.setValue(name + "@example.org");
		address.setVerificationCode(null);
		when(user.getPrimaryEmailAddress()).thenReturn(address);
		when(emails.findByValue(address.getValue())).thenReturn(address);
		when(user.asSubject().isPermitted(any(Permission.class))).thenAnswer(call -> {
			ProjectPermission permission = call.getArgument(0);
			return permission.getProject() == project && Set.of(grants).contains(permission.getPrivilege().getClass());
		});
		return user;
	}

	private void inject(Object manager) throws Exception {
		FieldUtils.writeField(manager, "userService", users, true);
		FieldUtils.writeField(manager, "urlService", urls, true);
		FieldUtils.writeField(manager, "mailService", mail, true);
	}

	private void verifyOnlyBcc(String name) {
		verify(mail).sendMailAsync(argThat(to -> to.isEmpty()), any(), eq(Set.of(name + "@example.org")),
				any(), any(), any(), any(), any(), any());
		verify(mail, times(1)).sendMailAsync(any(), any(), any(), any(), any(), any(), any(), any(), any());
	}

	@Test
	void checksIssueAccessForDirectRecipientsWatchersAndRegisteredParticipants() throws Exception {
		var manager = new IssueNotificationManager();
		inject(manager);
		FieldUtils.writeField(manager, "emailAddressService", emails, true);
		FieldUtils.writeField(manager, "queryPersonalizationService", mock(IssueQueryPersonalizationService.class), true);
		FieldUtils.writeField(manager, "watchService", mock(IssueWatchService.class), true);
		FieldUtils.writeField(manager, "mentionService", mock(IssueMentionService.class), true);
		FieldUtils.writeField(manager, "authorizationService", mock(IssueAuthorizationService.class), true);
		FieldUtils.writeField(manager, "userInfoManager", mock(VisitInfoService.class), true);

		var issue = mock(Issue.class, RETURNS_DEEP_STUBS);
		when(issue.getProject()).thenReturn(project);
		when(issue.getNumber()).thenReturn(42L);
		when(issue.getReference().toString()).thenReturn("#42");
		when(issue.getTitle()).thenReturn("Private");
		when(issue.isConfidential()).thenReturn(true);
		var author = recipient("author", AccessProject.class);
		when(author.isNotifyOwnEvents()).thenReturn(true);
		var watch = new IssueWatch();
		watch.setUser(recipient("reader", ConfidentialIssuePermission.class));
		watch.setWatching(true);
		var denied = new IssueWatch();
		denied.setUser(recipient("watcher", AccessProject.class));
		denied.setWatching(true);
		when(issue.getWatches()).thenReturn(List.of(watch, denied));
		recipient("participant", AccessProject.class);
		when(issue.getExternalParticipants()).thenReturn(new LinkedHashSet<>(List.of(new InternetAddress("participant@example.org"))));
		var group = mock(Group.class);
		var member = recipient("member", AccessProject.class);
		when(group.getMembers()).thenReturn(List.of(member));
		var mentioned = recipient("mentioned", AccessProject.class);
		when(users.findByName("mentioned")).thenReturn(mentioned);
		var text = mock(MarkdownText.class);
		when(text.getMentions()).thenReturn(List.of("mentioned"));
		when(text.getPlainContent()).thenReturn("@mentioned");
		var event = mock(IssueChanged.class);
		when(event.isSendNotifications()).thenReturn(true);
		when(event.getIssue()).thenReturn(issue);
		when(event.getUser()).thenReturn(author);
		when(event.getCommentText()).thenReturn(text);
		when(event.getActivityDescription()).thenReturn(new IssueStateChangeData("Open", "Closed", Map.of(), Map.of()).getActivityDescription());
		when(event.getActivityTitle()).thenReturn("State changed");
		when(event.getNewGroups()).thenReturn(Map.of("Group", group));
		var assignee = recipient("assignee", AccessProject.class);
		when(event.getNewUsers()).thenReturn(Map.of("Assignee", List.of(assignee)));
		manager.on(event);
		verifyOnlyBcc("reader");

		clearInvocations(mail);
		var moved = mock(IssuesMoved.class);
		when(moved.getActivityDescription()).thenReturn(IssuesMoved.DESCRIPTION);
		when(moved.getIssueIds()).thenReturn(List.of(42L));
		var issues = mock(IssueService.class);
		when(issues.load(42L)).thenReturn(issue);
		FieldUtils.writeField(manager, "issueService", issues, true);
		manager.on(moved);
		verifyOnlyBcc("reader");
	}

	@Test
	void packageSubscriptionsRequirePackageReadPermission() throws Exception {
		var manager = new PackNotificationManager();
		inject(manager);
		FieldUtils.writeField(manager, "emailAddressService", emails, true);
		var reader = recipient("reader", ReadPack.class);
		var guest = recipient("guest", ReadCode.class);
		var subscriptions = List.of(reader, guest).stream().map(user -> {
			var subscription = new PackQueryPersonalization();
			subscription.setUser(user);
			subscription.getQueries().add(new NamedPackQuery("all", null));
			subscription.getQuerySubscriptions().add("p:all");
			return subscription;
		}).toList();
		when(project.getPackQueryPersonalizations()).thenReturn(subscriptions);
		when(users.query()).thenReturn(List.of(reader, guest));
		for (var user : List.of(reader, guest)) {
			var global = user.getPackQueryPersonalization();
			when(global.getQueries()).thenReturn(new ArrayList<>(List.of(new NamedPackQuery("all", null))));
			when(global.getQuerySubscriptionSupport().getQuerySubscriptions()).thenReturn(new LinkedHashSet<>(List.of("p:all")));
		}
		var event = mock(PackPublished.class);
		var pack = mock(Pack.class, RETURNS_DEEP_STUBS);
		when(pack.getId()).thenReturn(5L);
		when(pack.getProject()).thenReturn(project);
		var publisher = mock(User.class);
		when(event.getUser()).thenReturn(publisher);
		when(event.getProject()).thenReturn(project);
		when(event.getPack()).thenReturn(pack);
		manager.on(event);
		verifyOnlyBcc("reader");
		verify(guest.asSubject(), times(1)).isPermitted(any(Permission.class));

		clearInvocations(mail);
		manager.notify(event, List.of("reader@example.org", "guest@example.org"));
		verifyOnlyBcc("reader");
	}

	@Test
	void commitSubscriptionsRequireCodeReadPermission() throws Exception {
		var manager = new CommitNotificationManager();
		FieldUtils.writeField(manager, "mailService", mail, true);
		FieldUtils.writeField(manager, "urlService", urls, true);
		var subscriptions = List.of(recipient("reader", ReadCode.class), recipient("guest", AccessProject.class)).stream().map(user -> {
			var subscription = new CommitQueryPersonalization();
			subscription.setUser(user);
			subscription.getQueries().add(new NamedCommitQuery("all", null));
			subscription.getQuerySubscriptions().add("p:all");
			return subscription;
		}).toList();
		when(project.getCommitQueryPersonalizations()).thenReturn(subscriptions);
		var commit = mock(RevCommit.class);
		var id = ObjectId.fromString("a".repeat(40));
		when(commit.name()).thenReturn(id.name());
		when(commit.getFullMessage()).thenReturn("Update README");
		when(commit.getAuthorIdent()).thenReturn(new PersonIdent("Alice", "alice@example.org"));
		when(project.getRevCommit(id, false)).thenReturn(commit);
		var event = new RefUpdated(project, "refs/heads/main", ObjectId.zeroId(), id) {
			@Override public Project getProject() { return project; }
		};
		manager.on(event);
		verifyOnlyBcc("reader");
	}

	@Test
	void buildSubscriptionsOwnEventsAndPostBuildActionsRequireProjectAccess() throws Exception {
		var manager = new BuildNotificationManager();
		inject(manager);
		FieldUtils.writeField(manager, "emailAddressService", emails, true);
		var guest = recipient("guest");
		when(guest.isNotifyOwnEvents()).thenReturn(true);
		var reader = recipient("reader", AccessProject.class, ReadCode.class);
		var member = recipient("member", AccessProject.class);
		var subscriptions = List.of(reader, member, recipient("denied")).stream().map(user -> {
			var subscription = new BuildQueryPersonalization();
			subscription.setUser(user);
			subscription.getQueries().add(new NamedBuildQuery("all", null));
			subscription.getQuerySubscriptions().add("p:all");
			return subscription;
		}).toList();
		when(project.getBuildQueryPersonalizations()).thenReturn(subscriptions);
		var build = mock(Build.class, RETURNS_DEEP_STUBS);
		doReturn(Build.Status.SUCCESSFUL).when(build).getStatus();
		when(build.getProject()).thenReturn(project);
		when(build.getNumber()).thenReturn(9L);
		when(build.getCommitHash()).thenReturn("a".repeat(40));
		when(urls.urlFor(build, true)).thenReturn("https://example.org/build");
		var event = mock(BuildFinished.class);
		when(event.getBuild()).thenReturn(build);
		when(event.getProject()).thenReturn(project);
		when(event.getUser()).thenReturn(guest);
		manager.on(event);
		verifyBuildRecipients();

		clearInvocations(mail);
		try (var security = mockStatic(SecurityUtils.class, CALLS_REAL_METHODS)) {
			var anonymous = mock(Subject.class);
			security.when(SecurityUtils::asAnonymous).thenReturn(anonymous);
			var pending = recipient("pending", AccessProject.class, ReadCode.class);
			pending.getPrimaryEmailAddress().setVerificationCode("pending");
			manager.notify(event, List.of("guest@example.org", "reader@example.org", "member@example.org",
					"unknown@example.org", "pending@example.org"));
			verifyBuildRecipients();

			clearInvocations(mail);
			when(anonymous.isPermitted(any(Permission.class))).thenAnswer(call ->
					((ProjectPermission) call.getArgument(0)).getPrivilege() instanceof AccessProject);
			manager.notify(event, List.of("unknown@example.org"));
			verify(mail).sendMailAsync(any(), any(), eq(Set.of("unknown@example.org")), any(), any(),
					eq("View details at https://example.org/build"), any(), any(), any());
		}
	}

	private void verifyBuildRecipients() {
		verify(mail).sendMailAsync(any(), any(), eq(Set.of("reader@example.org")), any(), any(),
				contains("Commit "), any(), any(), any());
		verify(mail).sendMailAsync(any(), any(), eq(Set.of("member@example.org")), any(), any(),
				eq("View details at https://example.org/build"), any(), any(), any());
		verify(mail, times(2)).sendMailAsync(any(), any(), any(), any(), any(), any(), any(), any(), any());
	}
}
