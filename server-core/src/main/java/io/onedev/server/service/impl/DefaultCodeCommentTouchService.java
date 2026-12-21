package io.onedev.server.service.impl;

import java.util.List;
import java.util.Set;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import io.onedev.server.event.Listen;
import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.event.entity.EntityRemoved;
import io.onedev.server.event.project.codecomment.CodeCommentCreated;
import io.onedev.server.event.project.codecomment.CodeCommentEdited;
import io.onedev.server.event.project.codecomment.CodeCommentReplyCreated;
import io.onedev.server.event.project.codecomment.CodeCommentReplyDeleted;
import io.onedev.server.event.project.codecomment.CodeCommentReplyEdited;
import io.onedev.server.event.project.codecomment.CodeCommentTouched;
import io.onedev.server.event.project.pullrequest.PullRequestCodeCommentDraftsPublished;
import io.onedev.server.model.AbstractEntity;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentTouch;
import io.onedev.server.model.Project;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.persistence.annotation.Transactional;
import io.onedev.server.persistence.dao.EntityCriteria;
import io.onedev.server.persistence.dao.Restrictions;
import io.onedev.server.service.CodeCommentTouchService;
import io.onedev.server.service.ProjectService;

@Singleton
public class DefaultCodeCommentTouchService extends BaseEntityService<CodeCommentTouch>
		implements CodeCommentTouchService {

	@Inject
	private ProjectService projectService;

	@Inject
	private TransactionService transactionService;

	@Inject
	private ListenerRegistry listenerRegistry;

	@Transactional
	@Override
	public void touch(Project project, Long commentId, boolean newComment) {
		touch(project.getId(), Set.of(commentId), newComment);
	}

	private void touch(Long projectId, Set<Long> commentIds, boolean newComment) {
		transactionService.runAfterCommit(() -> transactionService.runAsync(() -> {
			var project = projectService.load(projectId);
			if (!newComment) {
				getSession().createMutationQuery("delete from CodeCommentTouch where project = :project and commentId in :ids")
						.setParameter("project", project)
						.setParameterList("ids", commentIds)
						.executeUpdate();
			}
			for (var id : commentIds) {
				var touch = new CodeCommentTouch();
				touch.setProject(project);
				touch.setCommentId(id);
				dao.persist(touch);
			}
			listenerRegistry.post(new CodeCommentTouched(project));
		}));
	}

	@Sessional
	@Override
	public List<CodeCommentTouch> queryTouchesAfter(Long projectId, Long afterTouchId, int count) {
		EntityCriteria<CodeCommentTouch> criteria = EntityCriteria.of(CodeCommentTouch.class);
		criteria.add(Restrictions.eq("project.id", projectId));
		criteria.add(Restrictions.gt(AbstractEntity.PROP_ID, afterTouchId));
		return dao.query(criteria, 0, count);
	}
	
	@Transactional
	@Listen
	public void on(PullRequestCodeCommentDraftsPublished event) {
		touch(event.getProjectId(), event.getThreadIds(), false);
	}

	@Transactional
	@Listen
	public void on(CodeCommentCreated event) {
		touch(event.getProject(), event.getComment().getId(), true);
	}

	@Transactional
	@Listen
	public void on(CodeCommentEdited event) {
		touch(event.getProject(), event.getComment().getId(), false);
	}

	@Transactional
	@Listen
	public void on(CodeCommentReplyCreated event) {
		touch(event.getProject(), event.getComment().getId(), false);
	}

	@Transactional
	@Listen
	public void on(CodeCommentReplyEdited event) {
		touch(event.getProject(), event.getComment().getId(), false);
	}

	@Transactional
	@Listen
	public void on(CodeCommentReplyDeleted event) {
		touch(event.getProject(), event.getComment().getId(), false);
	}

	@Transactional
	@Listen
	public void on(EntityRemoved event) {
		if (event.getEntity() instanceof CodeComment comment && !comment.isDraft())
			touch(comment.getProject(), comment.getId(), false);
	}
	
}
