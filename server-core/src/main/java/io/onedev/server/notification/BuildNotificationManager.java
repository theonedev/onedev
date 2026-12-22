package io.onedev.server.notification;

import static io.onedev.server.notification.NotificationUtils.formatBuildSummary;
import static io.onedev.server.notification.NotificationUtils.formatBuildTitle;
import static io.onedev.server.notification.NotificationUtils.getEmailBody;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toSet;

import java.io.ObjectStreamException;
import java.io.Serializable;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.apache.shiro.authz.Permission;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.unbescape.html.HtmlEscape;

import com.google.common.collect.Lists;

import io.onedev.commons.loader.ManagedSerializedForm;
import io.onedev.server.event.Listen;
import io.onedev.server.event.project.build.BuildEvent;
import io.onedev.server.event.project.build.BuildUpdated;
import io.onedev.server.mail.MailService;
import io.onedev.server.model.Build;
import io.onedev.server.model.BuildQueryPersonalization;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.model.support.NamedQuery;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.search.entity.build.BuildQuery;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.security.permission.AccessProject;
import io.onedev.server.security.permission.ProjectPermission;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.UrlService;
import io.onedev.server.service.UserService;

@Singleton
public class BuildNotificationManager implements Serializable {
	
	private static final Logger logger = LoggerFactory.getLogger(BuildNotificationManager.class);

	@Inject
	private MailService mailService;

	@Inject
	private UrlService urlService;

	@Inject
	private UserService userService;

	@Inject
	private SettingService settingService;

	private void fillSubscribedQueryStrings(Map<User, Collection<String>> subscribedQueryStrings, 
			User user, @Nullable NamedQuery query) {
		if (query != null) {
			Collection<String> value = subscribedQueryStrings.get(user);
			if (value == null) {
				value = new HashSet<>();
				subscribedQueryStrings.put(user, value);
			}
			value.add(query.getQuery());
		}
	}
	
	@Sessional
	public void notify(BuildEvent event, Collection<String> emails) {
		// A post-build action explicitly selects the recipients of the full notification.
		notify(event, emails, true);
	}

	private void notify(BuildEvent event, Collection<String> emails, boolean includeCommit) {
		emails = emails.stream().filter(it -> !it.equals(User.getSystemNoreplyEmailAddress())).collect(toList());
		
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
			Map<User, Collection<String>> subscribedQueryStrings = new HashMap<>();
			for (BuildQueryPersonalization personalization: project.getBuildQueryPersonalizations()) {
				var user = personalization.getUser();
				for (String name : personalization.getQuerySubscriptionSupport().getQuerySubscriptions()) {
					String commonName = NamedQuery.getCommonName(name);
					if (commonName != null) {
						// Skip common query subscription if a personal query with same name exists
						if (NamedQuery.find(personalization.getQueries(), commonName) == null) {
							fillSubscribedQueryStrings(subscribedQueryStrings, user,
									NamedQuery.find(project.getNamedBuildQueries(), commonName));
						}
					}
					String personalName = NamedQuery.getPersonalName(name);
					if (personalName != null) {
						fillSubscribedQueryStrings(subscribedQueryStrings, user,
								NamedQuery.find(personalization.getQueries(), personalName));
					}
				}
			}

			Build build = event.getBuild();
			var notifyUsers = new HashSet<User>();
			if (event.getUser() != null && event.getUser().isNotifyOwnEvents())
				notifyUsers.add(event.getUser());
			for (Map.Entry<User, Collection<String>> entry: subscribedQueryStrings.entrySet()) {
				User user = entry.getKey();
				Permission permission = new ProjectPermission(build.getProject(), new AccessProject());
				if (user.asSubject().isPermitted(permission)) {
					for (String queryString: entry.getValue()) {
						User.push(user);
						try {
							if (BuildQuery.parse(event.getProject(), queryString, true, true).matches(build)) {
								notifyUsers.add(user);
								break;
							}
						} catch (Exception e) {
							String message = String.format("Error processing build subscription (user: %s, build: %s, query: %s)", 
									user.getName(), build.getReference().toString(null), queryString);
							logger.error(message, e);
						} finally {
							User.pop();
						}
					}
				}
			}
			
			subscribedQueryStrings.clear();
			for (User user: userService.query()) {
				for (String name: user.getBuildQueryPersonalization().getQuerySubscriptionSupport().getQuerySubscriptions()) {
					String globalName = NamedQuery.getCommonName(name);
					if (globalName != null) {
						// Skip common query subscription if a personal query with same name exists
						if (NamedQuery.find(user.getBuildQueryPersonalization().getQueries(), globalName) == null) {
							fillSubscribedQueryStrings(subscribedQueryStrings, user, 
									NamedQuery.find(settingService.getBuildSetting().getNamedQueries(), globalName));
						}
					}
					String personalName = NamedQuery.getPersonalName(name);
					if (personalName != null) {
						fillSubscribedQueryStrings(subscribedQueryStrings, user, 
								NamedQuery.find(user.getBuildQueryPersonalization().getQueries(), personalName));
					}
				}
			}

			for (Map.Entry<User, Collection<String>> entry: subscribedQueryStrings.entrySet()) {
				User user = entry.getKey();
				Permission permission = new ProjectPermission(build.getProject(), new AccessProject());
				if (user.asSubject().isPermitted(permission)) {
					for (String queryString: entry.getValue()) {
						User.push(user);
						try {
							if (BuildQuery.parse(null, queryString, true, true).matches(build)) {
								notifyUsers.add(user);
								break;
							}
						} catch (Exception e) {
							String message = String.format("Error processing build subscription (user: %s, build: %s, query: %s)", 
									user.getName(), build.getReference().toString(null), queryString);
							logger.error(message, e);
						} finally {
							User.pop();
						}
					}
				}
			}
			
			notifyUsers.stream()
					.filter(user -> user.getPrimaryEmailAddress() != null && user.getPrimaryEmailAddress().isVerified())
					.collect(groupingBy(user -> SecurityUtils.canReadCode(user.asSubject(), project),
							mapping(user -> user.getPrimaryEmailAddress().getValue(), toSet())))
					.forEach((includeCommit, emails) -> notify(event, emails, includeCommit));
		}				
	}

	public Object writeReplace() throws ObjectStreamException {
		return new ManagedSerializedForm(BuildNotificationManager.class);
	}

}
