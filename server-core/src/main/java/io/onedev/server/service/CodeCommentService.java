package io.onedev.server.service;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.apache.shiro.subject.Subject;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.User;
import io.onedev.server.search.entity.EntityQuery;
import io.onedev.server.util.CodeCommentDraft;
import io.onedev.server.util.criteria.Criteria;

public interface CodeCommentService extends EntityService<CodeComment> {

	enum PublishAction { APPROVE, REQUEST_CHANGES, PUBLISH }

	CodeComment load(Project project, Long commentId);

	long countDrafts(User author, PullRequest request);

	List<CodeCommentDraft> queryDrafts(User author, PullRequest request);

	/** Delete the supplied drafts, including replies to deleted threads. */
	void deleteDrafts(Subject subject, Project project, List<CodeCommentDraft> drafts);

	/** Publish the supplied drafts and optional review together, emitting a single PR activity. */
	void publishDrafts(Subject subject, PullRequestUpdate update, List<CodeCommentDraft> drafts,
			PublishAction action, @Nullable String note);

	Collection<CodeComment> query(Project project, ObjectId commitId, @Nullable String path);
	
	/**
	 * Returns only code comments visible to the specified user on the given commits.
	 * A null user sees only published comments.
	 */
	Collection<CodeComment> query(@Nullable User user, Project project, ObjectId... commitIds);
	
	/**
	 * Returns only code comments visible to the specified user in the file history.
	 * A null user sees only published comments.
	 */
	Map<CodeComment, PlanarRange> queryInHistory(@Nullable User user, Project project, ObjectId commitId, String path);
		
	/**
	 * Query published comments matching specified request and criteria
	 */
	List<CodeComment> query(Project project, @Nullable PullRequest request,
			EntityQuery<CodeComment> commentQuery, int firstResult, int maxResults);
	
	/**
	 * Counts published comments matching specified request and criteria
	 */
	int count(Project project, @Nullable PullRequest request, @Nullable Criteria<CodeComment> commentCriteria);

	/**
	 * Returns published comments by the creator within the inclusive date range.
	 */
	List<CodeComment> query(User creator, Date fromDate, Date toDate);

	void delete(Collection<CodeComment> comments, Project project);

	void delete(CodeComment comment);
	
    @Nullable
    CodeComment findByUUID(String uuid);

    void create(CodeComment comment);

	void update(CodeComment comment);

	void changeStatus(CodeComment comment, User user, boolean resolved);

	void changeStatus(Collection<CodeComment> comments, User user, boolean resolved);
	
	Collection<Long> getProjectIds();
	
}
