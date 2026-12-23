package io.onedev.server.notification;

import com.google.common.collect.Lists;
import io.onedev.server.service.EmailAddressService;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.UrlService;
import io.onedev.server.service.UserService;
import io.onedev.server.event.Listen;
import io.onedev.server.event.project.pack.PackEvent;
import io.onedev.server.mail.MailService;
import io.onedev.server.model.*;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.search.entity.pack.PackQuery;
import io.onedev.server.security.SecurityUtils;

import org.jspecify.annotations.Nullable;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;

import static io.onedev.server.notification.NotificationUtils.formatPackagePublication;
import static io.onedev.server.notification.NotificationUtils.formatPackageTitle;
import static io.onedev.server.notification.NotificationUtils.getEmailBody;

@Singleton
public class PackNotificationManager {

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
	public void notify(PackEvent event, Collection<String> emails) {
		notify(event, NotificationUtils.resolveRecipients(emailAddressService, emails));
	}

	private void notify(PackEvent event, Map<String, @Nullable User> recipients) {
		var pack = event.getPack();
		var project = pack.getProject();
		var emails = new HashSet<String>();
		recipients.forEach((email, user) -> {
			if (NotificationUtils.getAuthorizedSubject(user, project, "package #" + pack.getId(),
					subject -> SecurityUtils.canReadPack(subject, project)) != null)
				emails.add(email);
		});
		if (!emails.isEmpty()) {
			String subject = formatPackageTitle(pack);
			String summary = formatPackagePublication(pack);
			String url = urlService.urlFor(pack, true);
			String threadingReferences = "<" + pack.getProject().getPath() + "-pack-" + pack.getId() + "@onedev>";
			var body = getEmailBody(event, summary, url, false, null);
			mailService.sendMailAsync(Lists.newArrayList(), Lists.newArrayList(), emails, subject,
					body.html(), body.text(), null, null, threadingReferences);
		}
	}
	
	@Sessional
	@Listen
	public void on(PackEvent event) {
		if (event.getUser().getType() != User.Type.SERVICE) {
			Project project = event.getProject();
			Pack pack = event.getPack();
			var notifyUsers = new HashSet<User>();
			var topic = "package #" + pack.getId() + " in " + project.getPath();
			for (var personalization : project.getPackQueryPersonalizations())
				NotificationUtils.collectSubscriber(personalization, project::getNamedPackQuery, notifyUsers,
						query -> PackQuery.parse(project, query, true).matches(pack), topic);
			for (var user : userService.query())
				NotificationUtils.collectSubscriber(user.getPackQueryPersonalization(),
						name -> settingService.getPackSetting().getNamedQuery(name), notifyUsers,
						query -> PackQuery.parse(null, query, true).matches(pack), topic);

			notify(event, NotificationUtils.getSubscriptionRecipients(notifyUsers));
		}
	}

}
