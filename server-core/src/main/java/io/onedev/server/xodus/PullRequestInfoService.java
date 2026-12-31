package io.onedev.server.xodus;

import java.util.Collection;

import org.eclipse.jgit.lib.ObjectId;

import io.onedev.server.git.pullrequest.ComparisonBase;
import io.onedev.server.model.Project;

public interface PullRequestInfoService {

	Collection<Long> getPullRequestIds(Project project, ObjectId commitId);

	Collection<Long> getPullRequestIds(Project project, Long issueId);

	/** Local to the active project server where the Git calculation runs. */
	ComparisonBase.Cache getComparisonBaseCache(Long projectId);

	ComparisonBase.Cache getIncrementalComparisonBaseCache(Long projectId);
}
