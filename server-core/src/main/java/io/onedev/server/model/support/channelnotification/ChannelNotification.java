package io.onedev.server.model.support.channelnotification;

import java.io.Serial;
import java.io.Serializable;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;

import io.onedev.server.annotation.BuildQuery;
import io.onedev.server.annotation.CodeCommentQuery;
import io.onedev.server.annotation.CommitQuery;
import io.onedev.server.annotation.DependsOn;
import io.onedev.server.annotation.Editable;
import io.onedev.server.annotation.IssueQuery;
import io.onedev.server.annotation.PackQuery;
import io.onedev.server.annotation.PullRequestQuery;
import io.onedev.server.event.project.ProjectEvent;
import io.onedev.server.event.project.RefUpdated;
import io.onedev.server.event.project.build.BuildEvent;
import io.onedev.server.event.project.codecomment.CodeCommentEvent;
import io.onedev.server.event.project.issue.IssueEvent;
import io.onedev.server.event.project.pack.PackEvent;
import io.onedev.server.event.project.pullrequest.PullRequestEvent;
import io.onedev.server.search.entity.issue.IssueQueryParseOption;

@Editable
public class ChannelNotification implements Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

	private String webhookUrl;
	
	private boolean issues;
	
	private String issueQuery;
	
	private boolean pullRequests;
	
	private String pullRequestQuery;
	
	private boolean builds;
	
	private String buildQuery;
	
	private boolean codePush;
	
	private String commitQuery;

	private boolean codeComments;
	
	private String codeCommentQuery;

	private boolean packs;

	private String packQuery;

	@Editable(order=50, description="Everyone in this channel can see source snippets in pull request and code comment notifications.")
	@Pattern(regexp="http://.+|https://.+", message = "Url beginning with http/https is expected")
	@NotEmpty
	public String getWebhookUrl() {
		return webhookUrl;
	}

	public void setWebhookUrl(String webhookUrl) {
		this.webhookUrl = webhookUrl;
	}

	@Editable(order=100, name="Notify Issue Events")
	public boolean isIssues() {
		return issues;
	}

	public void setIssues(boolean issues) {
		this.issues = issues;
	}

	@Editable(order=200, name="Applicable Issues", placeholder="All")
	@IssueQuery(withOrder=false)
	@DependsOn(property="issues")
	public String getIssueQuery() {
		return issueQuery;
	}

	public void setIssueQuery(String issueQuery) {
		this.issueQuery = issueQuery;
	}
	
	@Editable(order=300, name="Notify Pull Request Events")
	public boolean isPullRequests() {
		return pullRequests;
	}

	public void setPullRequests(boolean pullRequests) {
		this.pullRequests = pullRequests;
	}

	@Editable(order=400, name="Applicable Pull Requests", placeholder="All")
	@PullRequestQuery(withOrder=false)
	@DependsOn(property="pullRequests")
	public String getPullRequestQuery() {
		return pullRequestQuery;
	}

	public void setPullRequestQuery(String pullRequestQuery) {
		this.pullRequestQuery = pullRequestQuery;
	}

	@Editable(order=500, name="Notify Build Events")
	public boolean isBuilds() {
		return builds;
	}

	public void setBuilds(boolean builds) {
		this.builds = builds;
	}

	@Editable(order=600, name="Applicable Builds", placeholder="All")
	@BuildQuery(withOrder=false, withUnfinishedCriteria=true)
	@DependsOn(property="builds")
	public String getBuildQuery() {
		return buildQuery;
	}

	public void setBuildQuery(String buildQuery) {
		this.buildQuery = buildQuery;
	}

	@Editable(order=700, name="Notify Code Push Events")
	public boolean isCodePush() {
		return codePush;
	}

	public void setCodePush(boolean codePush) {
		this.codePush = codePush;
	}

	@Editable(order=800, name="Applicable Commits", placeholder="All")
	@CommitQuery
	@DependsOn(property="codePush")
	public String getCommitQuery() {
		return commitQuery;
	}

	public void setCommitQuery(String commitQuery) {
		this.commitQuery = commitQuery;
	}

	@Editable(order=900, name="Notify Code Comment Events")
	public boolean isCodeComments() {
		return codeComments;
	}

	public void setCodeComments(boolean codeComments) {
		this.codeComments = codeComments;
	}

	@Editable(order=1000, name="Applicable Code Comments", placeholder="All")
	@CodeCommentQuery(withOrder=false)
	@DependsOn(property="codeComments")
	public String getCodeCommentQuery() {
		return codeCommentQuery;
	}

	public void setCodeCommentQuery(String codeCommentQuery) {
		this.codeCommentQuery = codeCommentQuery;
	}

	@Editable(order=1100, name="Notify Package Events")
	public boolean isPacks() {
		return packs;
	}

	public void setPacks(boolean packs) {
		this.packs = packs;
	}

	@Editable(order=1200, name="Applicable Packages", placeholder="All")
	@PackQuery(withOrder=false)
	@DependsOn(property="packs")
	public String getPackQuery() {
		return packQuery;
	}

	public void setPackQuery(String packQuery) {
		this.packQuery = packQuery;
	}

	public boolean matches(ProjectEvent event) {
		if (event instanceof IssueEvent) {
			if (isIssues()) {
				IssueQueryParseOption option = new IssueQueryParseOption();
				option.withOrder(false);
				return io.onedev.server.search.entity.issue.IssueQuery.parse(event.getProject(), getIssueQuery(), option, true)
						.matches(((IssueEvent)event).getIssue());
			} else {
				return false;
			}
		} else if (event instanceof BuildEvent) {
			if (isBuilds()) {
				return io.onedev.server.search.entity.build.BuildQuery.parse(event.getProject(), getBuildQuery(), false, true)
						.matches(((BuildEvent)event).getBuild());
			} else {
				return false;
			}
		} else if (event instanceof PullRequestEvent) {
			if (isPullRequests()) {
				return io.onedev.server.search.entity.pullrequest.PullRequestQuery.parse(event.getProject(), getPullRequestQuery(), false)
						.matches(((PullRequestEvent)event).getRequest());
			} else {
				return false;
			}
		} else if (event instanceof RefUpdated) {
			if (isCodePush()) {
				return io.onedev.server.search.commit.CommitQuery.parse(event.getProject(), getCommitQuery(), false)
						.matches((RefUpdated)event);
			} else {
				return false;
			}
		} else if (event instanceof CodeCommentEvent) {
			if (isCodeComments()) {
				return io.onedev.server.search.entity.codecomment.CodeCommentQuery.parse(event.getProject(), getCodeCommentQuery(), false)
						.matches(((CodeCommentEvent)event).getComment());
			} else {
				return false;
			}
		} else if (event instanceof PackEvent packEvent) {
			return isPacks() && io.onedev.server.search.entity.pack.PackQuery.parse(event.getProject(), getPackQuery(), false)
					.matches(packEvent.getPack());
		} else {
			return false;
		}
	}
	
}
