package io.onedev.server.service.impl;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Objects;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import io.onedev.server.persistence.dao.Order;
import io.onedev.server.persistence.dao.Restrictions;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Predicate;

import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.persistence.dao.EntityCriteria;

import org.joda.time.DateTime;
import org.jspecify.annotations.Nullable;

import com.google.common.base.Preconditions;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.event.project.pullrequest.PullRequestChanged;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestChange;
import io.onedev.server.model.PullRequestComment;
import io.onedev.server.model.PullRequestDescriptionRevision;
import io.onedev.server.model.User;
import io.onedev.server.model.support.pullrequest.MergeStrategy;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestDescriptionChangeData;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestMergeStrategyChangeData;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestTargetBranchChangeData;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestTitleChangeData;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestWorkInProgressChangeData;
import io.onedev.server.persistence.annotation.Transactional;
import io.onedev.server.service.PullRequestChangeService;
import io.onedev.server.service.PullRequestCommentService;
import io.onedev.server.service.PullRequestService;

@Singleton
public class DefaultPullRequestChangeService extends BaseEntityService<PullRequestChange>
		implements PullRequestChangeService {

	@Inject
	private PullRequestService pullRequestService;

	@Inject
	private ListenerRegistry listenerRegistry;

	@Inject
	private PullRequestCommentService commentService;

	@Transactional
	@Override
	public void create(PullRequestChange change, @Nullable String note) {
		createWithoutEvent(change, note);
		listenerRegistry.post(new PullRequestChanged(change, note));
	}

	@Transactional
	@Override
	public @Nullable PullRequestComment createWithoutEvent(PullRequestChange change, @Nullable String note) {
		Preconditions.checkState(change.isNew());
		dao.persist(change);
		change.getRequest().getChanges().add(change);
		if (note != null) {
			PullRequestComment comment = new PullRequestComment();
			comment.setContent(note);
			comment.setUser(change.getUser());
			comment.setRequest(change.getRequest());
			comment.setDate(new DateTime(change.getDate()).minusSeconds(1).toDate());
			commentService.createWithoutEvent(comment);
			return comment;
		}
		return null;
	}
	
	@Transactional
	@Override
	public void changeMergeStrategy(User user, PullRequest request, MergeStrategy mergeStrategy) {
		pullRequestService.lockForUpdate(request);
		if (request.getMergeStrategy() == mergeStrategy)
			return;
		PullRequestChange change = new PullRequestChange();
		change.setDate(new Date());
		change.setRequest(request);
		change.setData(new PullRequestMergeStrategyChangeData(request.getMergeStrategy(), mergeStrategy));
		change.setUser(user);
		create(change, null);
		request.setMergeStrategy(mergeStrategy);
		request.setMergePreview(null);
	}

	@Transactional
	@Override
	public void changeWorkInProgress(User user, PullRequest request, boolean workInProgress) {
		pullRequestService.lockForUpdate(request);
		if (request.isWorkInProgress() != workInProgress) {
			request.setWorkInProgress(workInProgress);

			PullRequestChange change = new PullRequestChange();
			change.setDate(new Date());
			change.setRequest(request);
			change.setData(new PullRequestWorkInProgressChangeData(workInProgress));
			change.setUser(user);
			create(change, null);
			dao.persist(request);
		}
	}

	@Transactional
	@Override
	public void changeTitle(User user, PullRequest request, String title) {
		String prevTitle = request.getTitle();
		if (!title.equals(prevTitle)) {
			request.setTitle(title);
			
			PullRequestChange change = new PullRequestChange();
			change.setDate(new Date());
			change.setRequest(request);
			change.setData(new PullRequestTitleChangeData(prevTitle, title));
			change.setUser(user);
			create(change, null);
			
			dao.persist(request);
		}
	}

	@Transactional
	@Override
	public void changeDescription(User user, PullRequest request, @Nullable String description) {
		String prevDescription = request.getDescription();
		if (!Objects.equals(description, prevDescription)) {
			if (description != null && description.length() > PullRequest.MAX_DESCRIPTION_LEN)
				throw new ExplicitException("Description too long");
			request.setDescription(description);
			request.setDescriptionRevisionCount(request.getDescriptionRevisionCount() + 1);

			PullRequestChange change = new PullRequestChange();
			change.setRequest(request);
			change.setUser(user);
			change.setData(new PullRequestDescriptionChangeData(prevDescription, request.getDescription()));
			create(change, null);
			dao.persist(request);

			var revision = new PullRequestDescriptionRevision();
			revision.setRequest(request);
			revision.setUser(user);
			revision.setOldContent(prevDescription);
			revision.setNewContent(description);
			dao.persist(revision);
		}
	}
	
	@Transactional
	@Override
	public void changeTargetBranch(User user, PullRequest request, String targetBranch) {
		pullRequestService.lockForUpdate(request);
		String prevTargetBranch = request.getTargetBranch();
		if (!targetBranch.equals(prevTargetBranch)) {
			request.setTargetBranch(targetBranch);
			request.getProject().cachePullRequestStackGraph(null);
			request.setMergePreview(null);
			
			PullRequestChange change = new PullRequestChange();
			change.setDate(new Date());
			change.setRequest(request);
			change.setData(new PullRequestTargetBranchChangeData(prevTargetBranch, targetBranch));
			change.setUser(user);
			create(change, null);
			
			dao.persist(request);
		}
	}

	@Override
	public List<PullRequestChange> query(User submitter, Date fromDate, Date toDate) {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<PullRequestChange> query = builder.createQuery(PullRequestChange.class);
		From<PullRequestChange, PullRequestChange> root = query.from(PullRequestChange.class);
		
		List<Predicate> predicates = new ArrayList<>();

		predicates.add(builder.equal(root.get(PullRequestChange.PROP_USER), submitter));
		predicates.add(builder.greaterThanOrEqualTo(root.get(PullRequestChange.PROP_DATE), fromDate));
		predicates.add(builder.lessThanOrEqualTo(root.get(PullRequestChange.PROP_DATE), toDate));
			
		query.where(predicates.toArray(new Predicate[0]));
		
		return getSession().createQuery(query).getResultList();
	}

	@Sessional
	@Override
	public List<PullRequestChange> queryAfter(Long projectId, Long afterChangeId, int count) {
		EntityCriteria<PullRequestChange> criteria = newCriteria();
		criteria.createCriteria("request").add(Restrictions.eq("targetProject.id", projectId));
		criteria.add(Restrictions.gt("id", afterChangeId));
		criteria.addOrder(Order.asc("id"));
		return query(criteria, 0, count);
	}

}
