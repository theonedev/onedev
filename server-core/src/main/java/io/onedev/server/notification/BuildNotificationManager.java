package io.onedev.server.notification;

import static io.onedev.server.notification.NotificationUtils.formatBuildSummary;
import static io.onedev.server.notification.NotificationUtils.formatBuildTitle;
import static io.onedev.server.notification.NotificationUtils.getEmailBody;

import java.io.ObjectStreamException;
import java.io.Serial;
import java.io.Serializable;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.jspecify.annotations.Nullable;
import org.unbescape.html.HtmlEscape;

import com.google.common.collect.Lists;

import io.onedev.commons.loader.ManagedSerializedForm;
import io.onedev.server.event.Listen;
import io.onedev.server.event.project.build.BuildEvent;
import io.onedev.server.event.project.build.BuildUpdated;
import io.onedev.server.mail.MailService;
import io.onedev.server.model.Build;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.search.entity.build.BuildQuery;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.EmailAddressService;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.UrlService;
import io.onedev.server.service.UserService;

@Singleton
public class BuildNotificationManager implements Serializable {

	@Inject
	private MailService mailService;

	@Inject
	private EmailAddressService emailAddressService;

	@Inject
	private UrlService urlService;

	@Inject
	private UserService userService;

	@Inject
	private SettingService settingService;

	@Sessional
	public void notify(BuildEvent event, Collection<String> emails) {
		notify(event, NotificationUtils.resolveRecipients(emailAddressService, emails));
	}

	private void notify(BuildEvent event, Map<String, @Nullable User> recipients) {
		var build = event.getBuild();
		var project = build.getProject();
		var withCommit = new HashSet<String>();
		var withoutCommit = new HashSet<String>();
		recipients.forEach((email, user) -> {
			var subject = NotificationUtils.getAuthorizedSubject(user, project, "build #" + build.getNumber(),
					it -> SecurityUtils.canAccessProject(it, project));
			if (subject != null) {
				if (SecurityUtils.canReadCode(subject, project))
					withCommit.add(email);
				else
					withoutCommit.add(email);
			}
		});
		notify(event, withCommit, true);
		notify(event, withoutCommit, false);
	}

	private void notify(BuildEvent event, Collection<String> emails, boolean includeCommit) {
		if (!emails.isEmpty()) {
			Build build = event.getBuild();

			String subject = formatBuildTitle(build);
			String url = urlService.urlFor(build, true);
			String threadingReferences = "<" + build.getProject().getPath() + "-build-" + build.getNumber() + "@onedev>";
			// Custom build templates can access the commit directly.
			var body = includeCommit
					? getEmailBody(event, formatBuildSummary(build), url, false, null)
					: new NotificationBody("<div><a href='" + HtmlEscape.escapeHtml5(url) + "'>View details</a></div>",
							"View details at " + url);
			mailService.sendMailAsync(Lists.newArrayList(), Lists.newArrayList(), emails, subject,
					body.html(), body.text(), null, null, threadingReferences);
		}
	}
	
	@Sessional
	@Listen
	public void on(BuildEvent event) {
		if (!event.isMinor() && !(event instanceof BuildUpdated) && (event.getUser() == null || event.getUser().getType() != User.Type.SERVICE)) {
			Project project = event.getProject();
			Build build = event.getBuild();
			var notifyUsers = new HashSet<User>();
			if (event.getUser() != null && event.getUser().isNotifyOwnEvents())
				notifyUsers.add(event.getUser());
			var topic = "build #" + build.getNumber() + " in " + project.getPath();
			for (var personalization : project.getBuildQueryPersonalizations())
				NotificationUtils.collectSubscriber(personalization, project::getNamedBuildQuery, notifyUsers,
						query -> BuildQuery.parse(project, query, true, true).matches(build), topic);
			for (var user : userService.query())
				NotificationUtils.collectSubscriber(user.getBuildQueryPersonalization(),
						name -> settingService.getBuildSetting().getNamedQuery(name), notifyUsers,
						query -> BuildQuery.parse(null, query, true, true).matches(build), topic);

			notify(event, NotificationUtils.getSubscriptionRecipients(notifyUsers));
		}				
	}

	@Serial
    public Object writeReplace() throws ObjectStreamException {
		return new ManagedSerializedForm(BuildNotificationManager.class);
	}

}
