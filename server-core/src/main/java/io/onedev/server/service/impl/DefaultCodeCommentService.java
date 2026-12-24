package io.onedev.server.service.impl;

import static io.onedev.server.model.CodeComment.SORT_FIELDS;
import static io.onedev.server.search.entity.EntitySort.Direction.ASCENDING;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import io.onedev.server.model.support.CompareContext;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

import org.apache.commons.lang3.time.DateUtils;
import org.apache.shiro.subject.Subject;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.revwalk.RevCommit;
import org.hibernate.Session;
import io.onedev.server.persistence.dao.Criterion;
import io.onedev.server.persistence.dao.Restrictions;
import org.hibernate.query.Query;
import org.hibernate.query.SelectionQuery;
import org.hibernate.query.sqm.tree.domain.SqmPath;
import org.jspecify.annotations.Nullable;

import com.google.common.base.Preconditions;

import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.OneDev;
import io.onedev.server.ai.CodeCommentSummarizer;
import io.onedev.server.event.Listen;
import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.event.project.codecomment.CodeCommentCreated;
import io.onedev.server.event.project.codecomment.CodeCommentDeleted;
import io.onedev.server.event.project.codecomment.CodeCommentEdited;
import io.onedev.server.event.project.codecomment.CodeCommentEvent;
import io.onedev.server.event.project.codecomment.CodeCommentReplyCreated;
import io.onedev.server.event.project.codecomment.CodeCommentStatusChanged;
import io.onedev.server.event.project.codecomment.CodeCommentsDeleted;
import io.onedev.server.event.project.codecomment.DraftCodeCommentSaved;
import io.onedev.server.event.project.pullrequest.PullRequestCodeCommentCreated;
import io.onedev.server.event.project.pullrequest.PullRequestCodeCommentDraftsPublished;
import io.onedev.server.git.BlobIdent;
import io.onedev.server.git.command.RevListOptions;
import io.onedev.server.git.service.GitService;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestChange;
import io.onedev.server.model.PullRequestComment;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.User;
import io.onedev.server.model.support.LastActivity;
import io.onedev.server.model.support.Mark;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.persistence.annotation.Transactional;
import io.onedev.server.persistence.dao.EntityCriteria;
import io.onedev.server.search.entity.EntityQuery;
import io.onedev.server.search.entity.EntitySort;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.PullRequestChangeService;
import io.onedev.server.service.PullRequestCommentService;
import io.onedev.server.service.PullRequestReviewService;
import io.onedev.server.util.CodeCommentDraft;
import io.onedev.server.util.ProjectScope;
import io.onedev.server.util.QueryUtils;
import io.onedev.server.util.criteria.Criteria;
import io.onedev.server.util.diff.DiffUtils;
import io.onedev.server.util.diff.WhitespaceOption;

@Singleton
public class DefaultCodeCommentService extends BaseEntityService<CodeComment> implements CodeCommentService {

	private final int MAX_HISTORY_COMMITS_TO_CHECK = 50000;
	
	private final int MAX_HISTORY_FILES_TO_CHECK = 500;

	@Inject
	private ListenerRegistry listenerRegistry;

	@Inject
	private CodeCommentReplyService codeCommentReplyService;

	@Inject
	private CodeCommentSummarizer summarizer;

	@Inject
	private PullRequestReviewService reviewService;

	@Inject
	private PullRequestChangeService changeService;

	@Inject
	private PullRequestCommentService commentService;

	@Sessional
	@Override
	public CodeComment load(Project project, Long commentId) {
		var comment = get(commentId);
		if (comment == null || !project.equals(comment.getProject()))
			throw new EntityNotFoundException("Code comment not found");
		return comment;
	}

	private Criterion visibleTo(@Nullable User user) {
		var published = Restrictions.eq(CodeComment.PROP_DRAFT, false);
		return user != null ? Restrictions.or(published, Restrictions.eq(CodeComment.PROP_USER, user)) : published;
	}

	@Transactional
	@Override
	public void create(CodeComment comment) {
		Preconditions.checkState(comment.isNew());
		
		comment.setLastActivity(new LastActivity(comment.getUser(), comment.getCreateDate(), CodeCommentCreated.DESCRIPTION));
		dao.persist(comment);
		summarizer.generateMissing(List.of(comment));

		if (comment.isDraft()) {
			listenerRegistry.post(new DraftCodeCommentSaved(comment));
			return;
		}
		listenerRegistry.post(new CodeCommentCreated(comment));
		
		PullRequest request = comment.getCompareContext().getPullRequest();
		if (request != null && comment.getCreateDate().after(request.getLastActivity().getDate())) 
			listenerRegistry.post(new PullRequestCodeCommentCreated(request, comment));
	}

	@Transactional
	@Override
	public void update(CodeComment comment) {
 		Preconditions.checkState(!comment.isNew());
		dao.persist(comment);
		summarizer.generateMissing(List.of(comment));
		if (comment.isDraft())
			listenerRegistry.post(new DraftCodeCommentSaved(comment));
		else
			listenerRegistry.post(new CodeCommentEdited(SecurityUtils.getUser(), comment));
	}
	
	private SelectionQuery<CodeComment> draftComments(PullRequest request, User author) {
		return getSession().createSelectionQuery("""
				from CodeComment c where c.compareContext.pullRequest = :request and c.user = :author and c.draft = true
				""", CodeComment.class).setParameter("request", request).setParameter("author", author);
	}

	private SelectionQuery<CodeCommentReply> draftReplies(PullRequest request, User author) {
		return getSession().createSelectionQuery("""
				select r from CodeCommentReply r join fetch r.comment c
				where c.compareContext.pullRequest = :request and r.user = :author and r.draft = true
				""", CodeCommentReply.class).setParameter("request", request).setParameter("author", author);
	}

	@Sessional
	@Override
	public long countDrafts(PullRequest request, User author) {
		return draftComments(request, author).getResultCount() + draftReplies(request, author).getResultCount();
	}

	@Sessional
	@Override
	public List<CodeCommentDraft> queryDrafts(PullRequest request, User author) {
		var dates = new LinkedHashMap<CodeCommentDraft, Date>();
		for (var comment : draftComments(request, author).getResultList())
			dates.put(new CodeCommentDraft(comment.getId(), null), comment.getCreateDate());
		for (var reply : draftReplies(request, author).getResultList())
			dates.put(new CodeCommentDraft(reply.getComment().getId(), reply.getId()), reply.getDate());
		return dates.keySet().stream().sorted(Comparator.comparing(dates::get)).toList();
	}

	@Transactional
	@Override
	public void deleteDrafts(Subject subject, Project project, List<CodeCommentDraft> drafts) {
		reviewService.checkAccess(subject, project);
		var deletedThreads = new HashSet<Long>();
		for (var draft : drafts) {
			if (draft.replyId() == null) {
				delete(draft.comment());
				deletedThreads.add(draft.commentId());
			}
		}
		// Deleting a thread already removes its replies.
		for (var draft : drafts) {
			if (draft.replyId() != null && !deletedThreads.contains(draft.commentId()))
				codeCommentReplyService.delete(draft.reply());
		}
	}

	@Transactional
	@Override
	public void publishDrafts(Subject subject, PullRequestUpdate update, List<CodeCommentDraft> drafts,
			PublishAction action, @Nullable String note) {
		var request = update.getRequest();
		var author = reviewService.checkAccess(subject, request.getProject());
		PullRequestChange change = null;
		PullRequestComment comment = null;
		if (action != PublishAction.PUBLISH) {
			change = reviewService.applyDecision(author, update, action == PublishAction.APPROVE);
			comment = changeService.createWithoutEvent(change, note);
		} else if (note != null) {
			comment = new PullRequestComment();
			comment.setRequest(request);
			comment.setUser(author);
			comment.setContent(note);
			commentService.createWithoutEvent(comment);
		}

		var publishDate = new Date();
		// Preserve draft order with one millisecond per item, ending at publication time.
		long timestamp = publishDate.getTime() - drafts.size() + 1;
		for (var draft : drafts) {
			var date = new Date(timestamp++);
			var thread = draft.comment();
			if (draft.replyId() == null) {
				thread.setDraft(false);
				thread.setCreateDate(date);
				thread.setLastActivity(new LastActivity(author, date, CodeCommentCreated.DESCRIPTION));
			} else {
				var reply = draft.reply();
				reply.setDraft(false);
				reply.setDate(date);
				thread.setLastActivity(new LastActivity(author, date, CodeCommentReplyCreated.DESCRIPTION));
			}
		}
		listenerRegistry.post(new PullRequestCodeCommentDraftsPublished(author, publishDate, request, change, comment, drafts));
	}

	@Transactional
	@Override
	public void changeStatus(CodeComment comment, User user, boolean resolved) {
		changeStatus(List.of(comment), user, resolved);
	}

	@Transactional
	@Override
	public void changeStatus(Collection<CodeComment> comments, User user, boolean resolved) {
		var changedIdsByProject = new HashMap<Project, Set<Long>>();
		for (var comment: comments) {
			if (!comment.isDraft() && comment.isResolved() != resolved) {
				comment.setResolved(resolved);
				comment.setStatusChangedBy(user);
				changedIdsByProject.computeIfAbsent(comment.getProject(), it -> new HashSet<>()).add(comment.getId());
			}
		}
		changedIdsByProject.forEach((project, ids) ->
				listenerRegistry.post(new CodeCommentStatusChanged(project, user, ids)));
	}

	@Transactional
	@Listen
	public void on(CodeCommentEvent event) {
		if (!(event instanceof CodeCommentCreated))
			event.getComment().setLastActivity(event.getLastActivity());
	}
	
	@Sessional
	@Override
	public Collection<CodeComment> query(Project project, ObjectId commitId, String path) {
		EntityCriteria<CodeComment> criteria = newCriteria();
		criteria.add(Restrictions.eq(CodeComment.PROP_PROJECT, project));
		criteria.add(Restrictions.eq(CodeComment.PROP_MARK + "." + Mark.PROP_COMMIT_HASH, commitId.name()));
		if (path != null)
			criteria.add(Restrictions.eq(CodeComment.PROP_MARK + "." + Mark.PROP_PATH, path));
		return query(criteria);
	}

	@Sessional
	@Override
	public Collection<CodeComment> query(@Nullable User user, Project project, ObjectId... commitIds) {
		Preconditions.checkArgument(commitIds.length > 0);
		
		EntityCriteria<CodeComment> criteria = newCriteria();
		criteria.add(Restrictions.eq(CodeComment.PROP_PROJECT, project));
		criteria.add(visibleTo(user));
		List<Criterion> criterions = new ArrayList<>();
		for (ObjectId commitId: commitIds) {
			criterions.add(Restrictions.eq(CodeComment.PROP_MARK + "." + Mark.PROP_COMMIT_HASH, commitId.name()));
		}
		criteria.add(Restrictions.or(criterions.toArray(new Criterion[0])));
		return query(criteria);
	}
	
	private GitService getGitService() {
		return OneDev.getInstance(GitService.class);
	}
	
	@Override
	public Map<CodeComment, PlanarRange> queryInHistory(@Nullable User user, Project project, ObjectId commitId, String path) {
		Map<CodeComment, PlanarRange> comments = new HashMap<>();
		Map<String, List<CodeComment>> commentsByCommit = new HashMap<>();
		String commitHash = commitId.name();

		EntityCriteria<CodeComment> criteria = EntityCriteria.of(CodeComment.class);
		criteria.add(Restrictions.eq(CodeComment.PROP_PROJECT, project));
		criteria.add(Restrictions.eq(CodeComment.PROP_MARK + "." + Mark.PROP_PATH, path));
		criteria.add(visibleTo(user));

		for (CodeComment comment: query(criteria)) {
			var mark = comment.getMark();
			String markedCommitHash = mark.getCommitHash();
			if (markedCommitHash.equals(commitHash))
				comments.put(comment, mark.getRange());
			else
				commentsByCommit.computeIfAbsent(markedCommitHash, ignored -> new ArrayList<>()).add(comment);
		}

		var commentedCommitIds = commentsByCommit.keySet().stream()
				.map(ObjectId::fromString).collect(Collectors.toSet());
		List<RevCommit> historyCommits = getGitService().sortValidCommits(project, commentedCommitIds);

		Date oldestDate = null;
		for (RevCommit commit: historyCommits) {
			var committer = commit.getCommitterIdent();
			if (committer == null)
				continue;
			var date = Date.from(committer.getWhenAsInstant());
			if (oldestDate == null || date.before(oldestDate))
				oldestDate = date;
		}
		if (oldestDate == null)
			return comments;

		var options = new RevListOptions()
				.revisions(List.of(commitHash))
				.after(DateUtils.addDays(oldestDate, -1))
				.count(MAX_HISTORY_COMMITS_TO_CHECK);
		var revisions = new HashSet<>(getGitService().revList(project, options));
		List<String> newLines = Preconditions.checkNotNull(project.readLines(
				new BlobIdent(commitHash, path, FileMode.REGULAR_FILE.getBits()),
				WhitespaceOption.IGNORE_TRAILING, true));

		historyCommits.sort((first, second) -> second.getCommitTime() - first.getCommitTime());
		int checkedHistoryFiles = 0;
		for (RevCommit historyCommit: historyCommits) {
			String historyHash = historyCommit.name();
			if (!revisions.contains(historyHash))
				continue;
			var commentsOnCommit = Preconditions.checkNotNull(commentsByCommit.get(historyHash));
			List<String> oldLines = project.readLines(
					new BlobIdent(historyHash, path, FileMode.REGULAR_FILE.getBits()),
					WhitespaceOption.IGNORE_TRAILING, false);
			if (oldLines == null)
				continue;

			Map<Integer, Integer> lineMapping = oldLines.size() + newLines.size() <= DiffUtils.MAX_DIFF_SIZE
					? DiffUtils.mapLines(oldLines, newLines)
					: Map.of();
			for (CodeComment comment: commentsOnCommit) {
				PlanarRange newRange = DiffUtils.mapRange(lineMapping, comment.getMark().getRange());
				if (newRange != null)
					comments.put(comment, newRange);
			}
			if (++checkedHistoryFiles == MAX_HISTORY_FILES_TO_CHECK)
				break;
		}
		return comments;
	}

	private Predicate[] getPredicates(Project project, @Nullable Criteria<CodeComment> criteria, @Nullable PullRequest request,
			CriteriaQuery<?> query, From<CodeComment, CodeComment> root, CriteriaBuilder builder) {
		List<Predicate> predicates = new ArrayList<>();
		predicates.add(visibleTo(null).toPredicate(builder, root::get));
		if (request != null) 
			predicates.add(builder.equal(QueryUtils.getPath(root, CodeComment.PROP_COMPARE_CONTEXT + "." + CompareContext.PROP_PULL_REQUEST), request));
		else 
			predicates.add(builder.equal(root.get(CodeComment.PROP_PROJECT), project));
		if (criteria != null) {
			var projectScope = new ProjectScope(project, false, false);
			predicates.add(criteria.getPredicate(projectScope, query, root, builder));
		}
		return predicates.toArray(new Predicate[0]);
	}
	
	@SuppressWarnings("rawtypes")
	private CriteriaQuery<CodeComment> buildCriteriaQuery(Project project, Session session,
			@Nullable PullRequest request, EntityQuery<CodeComment> commentQuery) {
		CriteriaBuilder builder = session.getCriteriaBuilder();
		CriteriaQuery<CodeComment> query = builder.createQuery(CodeComment.class);
		Root<CodeComment> root = query.from(CodeComment.class);
		
		query.where(getPredicates(project, commentQuery.getCriteria(), request, query, root, builder));

		List<jakarta.persistence.criteria.Order> orders = new ArrayList<>();
		for (EntitySort sort: commentQuery.getSorts()) {
			if (sort.getDirection() == ASCENDING)
				orders.add(builder.asc(QueryUtils.getPath(root, SORT_FIELDS.get(sort.getField()).getProperty())));
			else
				orders.add(builder.desc(QueryUtils.getPath(root, SORT_FIELDS.get(sort.getField()).getProperty())));
		}
		
		if (commentQuery.getCriteria() != null)
			orders.addAll(commentQuery.getCriteria().getPreferOrders(builder, root));

		var found = false;
		for (var order: orders) {
			if (order.getExpression() instanceof SqmPath) {
				var expr = (SqmPath) order.getExpression();
				if (expr.getReferencedPathSource().getPathName().equals(LastActivity.PROP_DATE)
						&& expr.getLhs() instanceof SqmPath
						&& ((SqmPath) expr.getLhs()).getReferencedPathSource().getPathName().equals(CodeComment.PROP_LAST_ACTIVITY)) {
					found = true;
					break;
				}
			}
		}
		if (!found)
			orders.add(builder.desc(QueryUtils.getPath(root, CodeComment.PROP_LAST_ACTIVITY + "." + LastActivity.PROP_DATE)));

		query.orderBy(orders);
		
		return query;
	}

	@Sessional
	@Override
	public List<CodeComment> query(Project project, @Nullable PullRequest request,
			EntityQuery<CodeComment> commentQuery, int firstResult, int maxResults) {
		CriteriaQuery<CodeComment> criteriaQuery = buildCriteriaQuery(project, getSession(), request, commentQuery);
		Query<CodeComment> query = getSession().createQuery(criteriaQuery);
		query.setFirstResult(firstResult);
		query.setMaxResults(maxResults);
		return query.getResultList();
	}
	
	@Sessional
	@Override
	public int count(Project project, @Nullable PullRequest request, @Nullable Criteria<CodeComment> commentCriteria) {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<Long> criteriaQuery = builder.createQuery(Long.class);
		Root<CodeComment> root = criteriaQuery.from(CodeComment.class);

		criteriaQuery.where(getPredicates(project, commentCriteria, request, criteriaQuery, root, builder));

		criteriaQuery.select(builder.count(root));
		return getSession().createQuery(criteriaQuery).uniqueResult().intValue();
	}

	@Transactional
	@Override
	public void delete(Collection<CodeComment> comments, Project project) {
		var published = new ArrayList<CodeComment>();
		for (var comment : comments) {
			dao.remove(comment);
			if (!comment.isDraft())
				published.add(comment);
		}
		if (!published.isEmpty())
			listenerRegistry.post(new CodeCommentsDeleted(project, published));
	}

	@Transactional
	@Override
	public void delete(CodeComment comment) {
		dao.remove(comment);
		if (!comment.isDraft())
			listenerRegistry.post(new CodeCommentDeleted(comment));
	}
	
	@Override
	public CodeComment findByUUID(String uuid) {
		EntityCriteria<CodeComment> criteria = newCriteria();
		criteria.add(Restrictions.eq(CodeComment.PROP_UUID, uuid));
		criteria.setCacheable(true);
		return find(criteria);
	}

	@Sessional
	@Override
	public List<CodeComment> query(User creator, Date fromDate, Date toDate) {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<CodeComment> query = builder.createQuery(CodeComment.class);
		From<CodeComment, CodeComment> root = query.from(CodeComment.class);
		
		List<Predicate> predicates = new ArrayList<>();

		predicates.add(visibleTo(null).toPredicate(builder, root::get));
		predicates.add(builder.equal(root.get(CodeComment.PROP_USER), creator));
		predicates.add(builder.greaterThanOrEqualTo(root.get(CodeComment.PROP_CREATE_DATE), fromDate));
		predicates.add(builder.lessThanOrEqualTo(root.get(CodeComment.PROP_CREATE_DATE), toDate));
			
		query.where(predicates.toArray(new Predicate[0]));
		
		return getSession().createQuery(query).getResultList();
	}

	@Sessional
	@Override
	public Collection<Long> getProjectIds() {
		CriteriaBuilder builder = getSession().getCriteriaBuilder();
		CriteriaQuery<Long> criteriaQuery = builder.createQuery(Long.class);
		Root<CodeComment> root = criteriaQuery.from(CodeComment.class);
		
		criteriaQuery.select(root.get(CodeComment.PROP_PROJECT).get(Project.PROP_ID));
		criteriaQuery.distinct(true);
		
		return getSession().createQuery(criteriaQuery).getResultList();
	}

}
