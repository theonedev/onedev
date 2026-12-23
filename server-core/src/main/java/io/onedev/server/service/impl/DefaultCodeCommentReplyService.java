package io.onedev.server.service.impl;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Predicate;

import com.google.common.base.Preconditions;

import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.event.project.codecomment.CodeCommentReplyCreated;
import io.onedev.server.event.project.codecomment.CodeCommentReplyDeleted;
import io.onedev.server.event.project.codecomment.CodeCommentReplyEdited;
import io.onedev.server.event.project.codecomment.DraftCodeCommentSaved;
import io.onedev.server.event.project.pullrequest.PullRequestCodeCommentReplyCreated;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.persistence.annotation.Transactional;
import io.onedev.server.persistence.dao.Restrictions;
import io.onedev.server.service.CodeCommentReplyService;

@Singleton
public class DefaultCodeCommentReplyService extends BaseEntityService<CodeCommentReply>
		implements CodeCommentReplyService {

	@Inject
	private ListenerRegistry listenerRegistry;

	@Transactional
	@Override
	public void create(User user, CodeComment comment, String content) {
		var reply = new CodeCommentReply();
		reply.setComment(comment);
		reply.setUser(user);
		reply.setContent(content);
		create(reply);
	}

	@Transactional
	@Override
	public void create(CodeCommentReply reply) {
		Preconditions.checkState(reply.isNew());
		CodeComment comment = reply.getComment();
		if (comment.isDraft())
			reply.setDraft(true);
		dao.persist(reply);

		if (reply.isDraft()) {
			listenerRegistry.post(new DraftCodeCommentSaved(comment));
			return;
		}
		listenerRegistry.post(new CodeCommentReplyCreated(reply));

		PullRequest request = comment.getCompareContext().getPullRequest();
		if (request != null) 
			listenerRegistry.post(new PullRequestCodeCommentReplyCreated(request, reply));
	}

	@Transactional
	@Override
	public void update(CodeCommentReply reply) {
 		Preconditions.checkState(!reply.isNew());
		dao.persist(reply);
		if (reply.isDraft() || reply.getComment().isDraft())
			listenerRegistry.post(new DraftCodeCommentSaved(reply.getComment()));
		else
			listenerRegistry.post(new CodeCommentReplyEdited(reply));
	}
	
	@Transactional
	@Override
	public void delete(CodeCommentReply reply) {
		super.delete(reply);
		if (!reply.isDraft() && !reply.getComment().isDraft())
			listenerRegistry.post(new CodeCommentReplyDeleted(reply));
	}
	
	@Sessional
	@Override
	public CodeCommentReply findByMessageId(String messageId) {
		var criteria = newCriteria();
		criteria.add(Restrictions.eq(CodeCommentReply.PROP_MESSAGE_ID, messageId));
		return find(criteria);
	}

	@Sessional
	@Override
	public List<CodeCommentReply> query(User creator, Date fromDate, Date toDate) {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<CodeCommentReply> query = builder.createQuery(CodeCommentReply.class);
		From<CodeCommentReply, CodeCommentReply> root = query.from(CodeCommentReply.class);
		
		List<Predicate> predicates = new ArrayList<>();

		predicates.add(builder.equal(root.get(CodeCommentReply.PROP_USER), creator));
		predicates.add(builder.greaterThanOrEqualTo(root.get(CodeCommentReply.PROP_DATE), fromDate));
		predicates.add(builder.lessThanOrEqualTo(root.get(CodeCommentReply.PROP_DATE), toDate));
			
		query.where(predicates.toArray(new Predicate[0]));
		
		return getSession().createQuery(query).getResultList();
	}

}
