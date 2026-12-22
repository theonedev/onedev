package io.onedev.server.workspace;

import jakarta.inject.Singleton;

import io.onedev.server.persistence.dao.Restrictions;

import io.onedev.server.model.WorkspaceQueryPersonalization;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.persistence.annotation.Transactional;
import io.onedev.server.persistence.dao.EntityCriteria;
import io.onedev.server.service.impl.BaseEntityService;

@Singleton
public class DefaultWorkspaceQueryPersonalizationService extends BaseEntityService<WorkspaceQueryPersonalization>
		implements WorkspaceQueryPersonalizationService {

	@Sessional
	@Override
	public WorkspaceQueryPersonalization find(Project project, User user) {
		EntityCriteria<WorkspaceQueryPersonalization> criteria = newCriteria();
		criteria.add(Restrictions.and(Restrictions.eq("project", project), Restrictions.eq("user", user)));
		criteria.setCacheable(true);
		return find(criteria);
	}

	@Transactional
	@Override
	public void createOrUpdate(WorkspaceQueryPersonalization personalization) {
		if (personalization.getQueries().isEmpty()) {
			if (!personalization.isNew())
				delete(personalization);
		} else {
			dao.persist(personalization);
		}
	}

}
