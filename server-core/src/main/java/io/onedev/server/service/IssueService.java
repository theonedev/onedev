package io.onedev.server.service;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Predicate;

import org.apache.shiro.subject.Subject;

import io.onedev.server.model.Issue;
import io.onedev.server.model.Iteration;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.search.entity.EntityQuery;
import io.onedev.server.util.IssueTimes;
import io.onedev.server.util.IterationAndIssueState;
import io.onedev.server.util.ProjectIssueStateStat;
import io.onedev.server.util.ProjectScope;
import io.onedev.server.util.criteria.Criteria;
import io.onedev.server.web.component.issue.workflowreconcile.UndefinedFieldResolution;
import io.onedev.server.web.component.issue.workflowreconcile.UndefinedFieldValue;
import io.onedev.server.web.component.issue.workflowreconcile.UndefinedFieldValuesResolution;
import io.onedev.server.web.component.issue.workflowreconcile.UndefinedStateResolution;

public interface IssueService extends EntityService<Issue> {
	
    @Nullable
    Issue find(Project project, long number);

    @Nullable
    Issue find(String uuid);

	@Nullable
	Issue findByMessageId(String messageId);

	void open(Issue issue);
	
	void open(Issue issue, Collection<String> listeningEmailAddresses);
	
	void togglePin(Issue issue);
	
	Long getNextNumber(Project numberScope);
	
	void resetNextNumber(Project numberScope);
	
	/** Returns all pinned issues in the project. The caller must filter them by issue access. */
	List<Issue> queryPinned(Project project);

	Predicate[] buildPredicates(Subject subject, @Nullable ProjectScope projectScope, 
			@Nullable Criteria<Issue> criteria, CriteriaQuery<?> query, CriteriaBuilder builder, 
			From<Issue, Issue> issue);
	
	List<jakarta.persistence.criteria.Order> buildOrders(EntityQuery<Issue> query, CriteriaBuilder builder,
			From<Issue, Issue> issue, List<jakarta.persistence.criteria.Order> preferOrders);
	
	List<Issue> query(Subject subject, @Nullable ProjectScope projectScope, EntityQuery<Issue> query, 
			boolean loadExtraInfo, int firstResult, int maxResults);
	
	int count(Subject subject, @Nullable ProjectScope projectScope, @Nullable Criteria<Issue> criteria);
	
	IssueTimes queryTimes(Subject subject, ProjectScope projectScope, @Nullable Criteria<Issue> criteria);
	
	Collection<String> getUndefinedStates();
	
	void fixUndefinedStates(Map<String, UndefinedStateResolution> resolutions);
	
	Collection<String> getUndefinedFields();
	
	void fixUndefinedFields(Map<String, UndefinedFieldResolution> resolutions);
	
	Collection<UndefinedFieldValue> getUndefinedFieldValues();
	
	void fixUndefinedFieldValues(Map<String, UndefinedFieldValuesResolution> resolutions);
	
	void fixStateAndFieldOrdinals();
	
	@Override
	void delete(Issue issue);
	
	void move(User user, Collection<Issue> issues, Project sourceProject, Project targetProject);

	void copy(Collection<Issue> issues, Project sourceProject, Project targetProject);
	
	void delete(Collection<Issue> issues, Project project);
	
	Collection<IterationAndIssueState> queryIterationAndIssueStates(Project project, Collection<Iteration> iterations);
	
	List<ProjectIssueStateStat> queryStateStats(Subject subject, Collection<Project> projects);
	
	Collection<Iteration> queryUsedIterations(Project project);

	void clearSchedules(Project project, Collection<Iteration> iterations);
	
	List<Issue> queryAfter(Long projectId, Long afterIssueId, int count);

	Collection<Long> parseFixedIssueIds(Project project, String commitMessage);
	
	List<Issue> loadIssues(List<Long> issueIds);

	Collection<Long> getProjectIds();

	List<Issue> query(User submitter, Date fromDate, Date toDate);

	String suggestBranchSuffix(Issue issue);

	default String suggestBranch(Issue issue) {
		return issue.getBranchName(suggestBranchSuffix(issue));
	}

	default String ensureBranch(Subject subject, Issue issue, @Nullable String baseRevision) {
		return ensureBranch(subject, issue, baseRevision, null);
	}

	/** A null suffix requests a generated name. An empty suffix uses just the prefix and issue number. */
	String ensureBranch(Subject subject, Issue issue, @Nullable String baseRevision, @Nullable String suffix);
	
}
