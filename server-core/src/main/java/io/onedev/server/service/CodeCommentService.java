package io.onedev.server.service;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import org.eclipse.jgit.lib.ObjectId;

import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.search.entity.EntityQuery;
import io.onedev.server.util.criteria.Criteria;

public interface CodeCommentService extends EntityService<CodeComment> {
	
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
	 * Returns only matching code comments visible to the specified viewer.
	 * A null viewer sees only published comments.
	 */
	List<CodeComment> query(@Nullable User viewer, Project project, @Nullable PullRequest request,
			EntityQuery<CodeComment> commentQuery, int firstResult, int maxResults);
	
	/**
	 * Counts only matching code comments visible to the specified viewer.
	 * A null viewer sees only published comments.
	 */
	int count(@Nullable User viewer, Project project, @Nullable PullRequest request, @Nullable Criteria<CodeComment> commentCriteria);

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
