package io.onedev.server.event.project.issue;

import static io.onedev.server.model.support.ActivityDescription.action;
import static org.unbescape.html.HtmlEscape.escapeHtml5;

import io.onedev.server.OneDev;
import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.model.Issue;
import io.onedev.server.model.Project;
import io.onedev.server.model.support.Activity;
import io.onedev.server.model.support.ActivityDescription;
import io.onedev.server.notification.ActivityDetail;
import io.onedev.server.persistence.dao.Dao;
import io.onedev.server.security.SecurityUtils;

import java.io.Serial;
import java.util.Collection;
import java.util.Date;
import java.util.stream.Collectors;

public class IssuesMoved extends ProjectEvent implements Activity {
	
	@Serial
	private static final long serialVersionUID = 1L;

	public static final ActivityDescription DESCRIPTION =
			action("moved this issue", "This issue was moved");
	
	private final Long sourceProjectId;
	
	private final Collection<Long> issueIds;
	
	public IssuesMoved(Project sourceProject, Project targetProject, Collection<Issue> issues) {
		super(SecurityUtils.getUser(), new Date(), targetProject);
		sourceProjectId = sourceProject.getId();
		issueIds = issues.stream().map(Issue::getId).collect(Collectors.toSet());
	}

	public Project getSourceProject() {
		return OneDev.getInstance(Dao.class).load(Project.class, sourceProjectId);
	}

	public Project getTargetProject() {
		return getProject();
	}
	
	public Collection<Long> getIssueIds() {
		return issueIds;
	}

	@Override
	public String getActivityTitle() {
		return "Moved";
	}

	@Override
	public ActivityDescription getActivityDescription() {
		return DESCRIPTION;
	}

	@Override
	public ActivityDetail getActivityDetail() {
		var previous = getSourceProject().getPath();
		var current = getTargetProject().getPath();
		return new ActivityDetail(
				"Previous project: " + escapeHtml5(previous) + "<br>Current project: " + escapeHtml5(current) + "<br>",
				"Previous project: " + previous + "\nCurrent project: " + current + "\n");
	}
}
