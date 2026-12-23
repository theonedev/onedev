package io.onedev.server.notification;

import com.google.common.collect.Lists;
import io.onedev.server.event.Listen;
import io.onedev.server.event.project.RefUpdated;
import io.onedev.server.mail.MailService;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.search.commit.CommitQuery;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.UrlService;

import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.revwalk.RevCommit;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.HashSet;

import static io.onedev.server.notification.NotificationUtils.formatCommitSummary;
import static io.onedev.server.notification.NotificationUtils.formatCommitTitle;
import static io.onedev.server.notification.NotificationUtils.getEmailBody;

@Singleton
public class CommitNotificationManager {

	@Inject
	private MailService mailService;

	@Inject
	private UrlService urlService;

	@Sessional
	@Listen
	public void on(RefUpdated event) {
		if (!event.getNewCommitId().equals(ObjectId.zeroId())) {
			Project project = event.getProject();
			RevCommit commit = project.getRevCommit(event.getNewCommitId(), false);
			if (commit != null) {
				var notifyUsers = new HashSet<User>();
				var topic = "commit " + commit.name();
				for (var personalization : project.getCommitQueryPersonalizations())
					NotificationUtils.collectSubscriber(personalization, project::getNamedCommitQuery, notifyUsers,
							query -> CommitQuery.parse(project, query, true).matches(event), topic);

				var notifyEmails = new HashSet<String>();
				for (var user : notifyUsers) {
					var email = NotificationUtils.getNotificationAddress(user, project, topic,
							subject -> SecurityUtils.canReadCode(subject, project));
					if (email != null)
						notifyEmails.add(email);
				}

				if (!notifyEmails.isEmpty()) {
					String subject = formatCommitTitle(event, commit);
					String summary = formatCommitSummary(event, commit);
					String url = urlService.urlFor(project, commit, true);
					String threadingReferences = "<commit-" + commit.name() + "@onedev>";
					var body = getEmailBody(event, summary, url, false, null);
					mailService.sendMailAsync(Lists.newArrayList(), Lists.newArrayList(), notifyEmails, subject,
							body.html(), body.text(),
							null, commit.getAuthorIdent().getName(), threadingReferences);
				}
			}
		}
	}
}
