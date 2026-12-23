package io.onedev.server.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import jakarta.mail.internet.InternetAddress;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.server.OneDev;
import io.onedev.server.event.project.issue.IssueChanged;
import io.onedev.server.mail.MailService;
import io.onedev.server.model.Issue;
import io.onedev.server.model.IssueChange;
import io.onedev.server.model.User;
import io.onedev.server.model.support.administration.emailtemplates.EmailTemplates;
import io.onedev.server.model.support.issue.changedata.IssueStateChangeData;
import io.onedev.server.oem.OemUtils;
import io.onedev.server.service.EmailAddressService;
import io.onedev.server.service.IssueQueryPersonalizationService;
import io.onedev.server.service.IssueWatchService;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.UserService;

class IssueNotificationManagerTest {

	@Test
	void usesStateChangeTitleInSubjectAndDescriptionInSummaryAndList() throws Exception {
		var manager = new IssueNotificationManager();
		var mail = mock(MailService.class);
		FieldUtils.writeField(manager, "mailService", mail, true);
		FieldUtils.writeField(manager, "emailAddressService", mock(EmailAddressService.class), true);
		FieldUtils.writeField(manager, "userService", mock(UserService.class), true);
		FieldUtils.writeField(manager, "queryPersonalizationService", mock(IssueQueryPersonalizationService.class), true);
		FieldUtils.writeField(manager, "watchService", mock(IssueWatchService.class), true);

		var issue = mock(Issue.class, RETURNS_DEEP_STUBS);
		when(issue.getTitle()).thenReturn("Fix login");
		when(issue.getReference().toString()).thenReturn("#42");
		when(issue.getWatches()).thenReturn(List.of());
		when(issue.getExternalParticipants()).thenReturn(new LinkedHashSet<>(List.of(new InternetAddress("bob@example.org"))));
		var author = mock(User.class);
		when(author.getDisplayName()).thenReturn("Alice");
		var change = new IssueChange();
		change.setIssue(issue);
		change.setUser(author);
		change.setData(new IssueStateChangeData("Open", "Closed", Map.of(), Map.of()));
		var event = new IssueChanged(change, null) {
			@Override public Issue getIssue() { return issue; }
			@Override public IssueChange getChange() { return change; }
			@Override public User getUser() { return author; }
			@Override public String getUrl() { return "https://example.org/issue"; }
		};

		try (var app = mockStatic(OneDev.class); var oem = mockStatic(OemUtils.class)) {
			oem.when(OemUtils::getProductName).thenReturn("OneDev");
			app.when(() -> OneDev.getInstance(ObjectMapper.class)).thenReturn(new ObjectMapper());
			var settings = mock(SettingService.class);
			var templates = new EmailTemplates();
			templates.setIssueNotification("${eventSummary}");
			when(settings.getEmailTemplates()).thenReturn(templates);
			app.when(() -> OneDev.getInstance(SettingService.class)).thenReturn(settings);
			app.when(() -> OneDev.getInstance(MailService.class)).thenReturn(mail);

			manager.on(event);
			verify(mail).sendMailAsync(any(), any(), argThat(bcc -> bcc.contains("bob@example.org")),
					eq("[Issue #42] (State changed) Fix login"), any(), eq("Alice changed the state"),
					any(), eq("Alice"), any());
			assertEquals("changed the state", event.getLastActivity().getDescription());
			assertEquals("[Issue #42] (State changed & Mentioned You) Fix login",
					NotificationUtils.getSubject(issue, event.getActivityTitle(), true));
		}
	}

}
