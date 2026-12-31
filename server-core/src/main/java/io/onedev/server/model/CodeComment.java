package io.onedev.server.model;

import static io.onedev.server.model.CodeComment.PROP_CREATE_DATE;
import static io.onedev.server.search.entity.EntitySort.Direction.DESCENDING;

import java.io.Serial;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

import com.google.common.collect.Lists;

import io.onedev.server.OneDev;
import io.onedev.server.attachment.AttachmentStorageSupport;
import io.onedev.server.git.pullrequest.ComparisonBase;
import io.onedev.server.git.service.GitService;
import io.onedev.server.model.support.CompareContext;
import io.onedev.server.model.support.LastActivity;
import io.onedev.server.model.support.Mark;
import io.onedev.server.model.support.ProjectBelonging;
import io.onedev.server.search.entity.SortField;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.UserService;
import io.onedev.server.util.CodeCommentSnippet;
import io.onedev.server.xodus.VisitInfoService;

@Entity
@Table(indexes={
		@Index(columnList="project_id"), @Index(columnList="user_id"),
		@Index(columnList="statusChangedBy_id"), @Index(columnList="request_id"),
		@Index(columnList=Mark.PROP_COMMIT_HASH), @Index(columnList=Mark.PROP_PATH),
		@Index(columnList=PROP_CREATE_DATE), @Index(columnList=LastActivity.COLUMN_DATE)})
public class CodeComment extends ProjectBelonging implements AttachmentStorageSupport {
	
	@Serial
	private static final long serialVersionUID = 1L;
	
	public static final int MAX_CONTENT_LEN = 100000;

	public static final int MAX_SUMMARY_LEN = 200;
	
	public static final String PROP_PROJECT = "project";
	
	public static final String PROP_REQUEST = "request";
	
	public static final String NAME_CONTENT = "Content";
	
	public static final String PROP_CONTENT = "content";
	
	public static final String NAME_REPLY = "Reply";
	
	public static final String NAME_PATH = "Path";
	
	public static final String PROP_MARK = "mark";
	
	public static final String NAME_CREATE_DATE = "Create Date";
	
	public static final String PROP_CREATE_DATE = "createDate";
	
	public static final String NAME_LAST_ACTIVITY_DATE = "Last Activity Date";
	
	public static final String PROP_LAST_ACTIVITY = "lastActivity";
	
	public static final String NAME_RESOLVED = "Status";
	
	public static final String PROP_RESOLVED = "resolved";

	public static final String PROP_DRAFT = "draft";
	
	public static final String PROP_USER = "user";
	
	public static final String PROP_UUID = "uuid";

	public static final List<String> QUERY_FIELDS = Lists.newArrayList(
			NAME_CONTENT, NAME_REPLY, NAME_PATH, NAME_CREATE_DATE, NAME_LAST_ACTIVITY_DATE);

	public static final Map<String, SortField<CodeComment>> SORT_FIELDS = new LinkedHashMap<>();
	static {
		SORT_FIELDS.put(NAME_RESOLVED, new SortField<>(PROP_RESOLVED));
		SORT_FIELDS.put(NAME_CREATE_DATE, new SortField<>(PROP_CREATE_DATE, DESCENDING));
		SORT_FIELDS.put(NAME_LAST_ACTIVITY_DATE, new SortField<>(PROP_LAST_ACTIVITY + "." + LastActivity.PROP_DATE, DESCENDING));
	}

	@ManyToOne(fetch=FetchType.LAZY)
	@JoinColumn(nullable=false)
	private Project project;

	@ManyToOne(fetch=FetchType.LAZY)
	@JoinColumn
	private PullRequest request;
	
	@ManyToOne(fetch=FetchType.LAZY)
	@JoinColumn(nullable=false)
	private User user;
	
	@Column(nullable=false, length=MAX_CONTENT_LEN)
	private String content;

	@Column(length=MAX_SUMMARY_LEN)
	private String summary;
	
	@Column(nullable=false)
	private Date createDate = new Date();

	@Embedded
	private LastActivity lastActivity;
	
	@Embedded
	private Mark mark;
	
	@Embedded
	private CompareContext compareContext;
	
	private boolean resolved;

	private boolean draft;

	@ManyToOne(fetch=FetchType.LAZY)
	private User statusChangedBy;

	@OneToMany(mappedBy="comment", cascade=CascadeType.REMOVE)
	private Collection<CodeCommentMention> mentions = new ArrayList<>();
	
	@OneToMany(mappedBy="comment", cascade=CascadeType.REMOVE)
	private Collection<CodeCommentReply> replies = new ArrayList<>();
	
	@OneToMany(mappedBy="comment", cascade=CascadeType.REMOVE)
	private Collection<PendingSuggestionApply> pendingSuggestionApplies = new ArrayList<>();

	@OneToMany(mappedBy="codeComment", cascade=CascadeType.REMOVE)
	private Collection<Workspace> workspaces = new ArrayList<>();
		
	@Column(nullable=false)
	private String uuid = UUID.randomUUID().toString();
	
	private transient Collection<User> participants;

	private transient Optional<CodeCommentSnippet> snippet;
	
	@Override
	public Project getProject() {
		return project;
	}

	public void setProject(Project project) {
		this.project = project;
	}

	@Nullable
	public PullRequest getRequest() {
		return request;
	}

	public void setRequest(@Nullable PullRequest request) {
		this.request = request;
	}

	public User getUser() {
		return user;
	}

	public void setUser(@Nullable User user) {
		this.user = user;
	}

	public String getContent() {
		return content;
	}
	
	public void setContent(String content) {
		content = StringUtils.abbreviate(content, MAX_CONTENT_LEN);
		if (!content.equals(this.content))
			summary = null;
		this.content = content;
	}

	@Nullable
	public String getSummary() {
		return summary;
	}

	public void setSummary(@Nullable String summary) {
		this.summary = StringUtils.abbreviate(summary, MAX_SUMMARY_LEN);
	}

	public String getTitle() {
		return summary != null ? summary : StringUtils.abbreviate(StringUtils.normalizeSpace(content), MAX_SUMMARY_LEN);
	}

	public Date getCreateDate() {
		return createDate;
	}

	public void setCreateDate(Date createDate) {
		this.createDate = createDate;
	}

	public Mark getMark() {
		return mark;
	}

	public void setMark(Mark mark) {
		this.mark = mark;
		snippet = null;
	}

	public String getFileLocation() {
		var range = mark.getRange();
		var location = mark.getPath() + ":" + (range.getFromRow() + 1);
		if (range.getToRow() != range.getFromRow())
			location += "-" + (range.getToRow() + 1);
		return location;
	}

	@Nullable
	public CodeCommentSnippet getSnippet() {
		if (snippet == null)
			snippet = Optional.ofNullable(CodeCommentSnippet.of(getProject(), getMark()));
		return snippet.orElse(null);
	}

	public Collection<CodeCommentReply> getReplies() {
		return replies;
	}

	public void setReplies(Collection<CodeCommentReply> replies) {
		this.replies = replies;
	}

	public List<CodeCommentReply> getVisibleReplies(@Nullable User user) {
		return getReplies().stream().filter(reply -> reply.isVisibleTo(user))
				.sorted(Comparator.comparing(CodeCommentReply::getDate)).toList();
	}

	public Collection<PendingSuggestionApply> getPendingSuggestionApplies() {
		return pendingSuggestionApplies;
	}

	public void setPendingSuggestionApplies(Collection<PendingSuggestionApply> pendingSuggestionApplies) {
		this.pendingSuggestionApplies = pendingSuggestionApplies;
	}

	public Collection<Workspace> getWorkspaces() {
		return workspaces;
	}

	public String getUUID() {
		return uuid;
	}

	public void setUUID(String uuid) {
		this.uuid = uuid;
	}
	
	public CompareContext getCompareContext() {
		return compareContext;
	}

	public void setCompareContext(CompareContext compareContext) {
		this.compareContext = compareContext;
	}

	/** PR diffs store zero for the PR base or the previous update head for an incremental diff. */
	public ComparisonBase getEffectiveComparisonBase() {
		var oldCommitHash = compareContext.getOldCommitHash();
		var newCommitHash = compareContext.getNewCommitHash();
		if (request != null && !oldCommitHash.equals(newCommitHash))
			return request.getUpdateComparison(oldCommitHash, newCommitHash).base();
		return new ComparisonBase(compareContext.getOldCommitId(), true);
	}

	public LastActivity getLastActivity() {
		return lastActivity;
	}

	public void setLastActivity(LastActivity lastActivity) {
		this.lastActivity = lastActivity;
	}

	public boolean isResolved() {
		return resolved;
	}

	public void setResolved(boolean resolved) {
		this.resolved = resolved;
	}

	public boolean isDraft() {
		return draft;
	}

	public void setDraft(boolean draft) {
		this.draft = draft;
	}

	public boolean isVisibleTo(@Nullable User user) {
		return !isDraft() || getUser().equals(user);
	}

	@Nullable
	public User getStatusChangedBy() {
		return statusChangedBy;
	}

	public void setStatusChangedBy(@Nullable User statusChangedBy) {
		this.statusChangedBy = statusChangedBy;
	}

	public Collection<CodeCommentMention> getMentions() {
		return mentions;
	}

	public void setMentions(Collection<CodeCommentMention> mentions) {
		this.mentions = mentions;
	}

	public boolean isVisitedAfter(Date date) {
		User user = SecurityUtils.getAuthUser();
		if (user != null) {
			Date visitDate = OneDev.getInstance(VisitInfoService.class).getCodeCommentVisitDate(user, this);
			return visitDate != null && visitDate.getTime()>date.getTime();
		} else {
			return true;
		}
	}
	
	public boolean isCommitMissing() {
		GitService gitService = OneDev.getInstance(GitService.class);
		return !gitService.hasObjects(project, mark.getCommitId());
	}

	@Override
	public Project getAttachmentProject() {
		return project;
	}
	
	@Override
	public String getAttachmentGroup() {
		return uuid;
	}

	public static String getChangeObservable(Long commentId) {
		return "code-comment:" + commentId;
	}

	public static String getTitleChangeObservable(Long commentId) {
		return "code-comment-title:" + commentId;
	}

	public List<User> getParticipants() {
		if (participants == null) {
			participants = new LinkedHashSet<>();
			participants.add(getUser());
			for (CodeCommentReply reply: getReplies()) {
				if (!reply.isDraft())
					participants.add(reply.getUser());
			}
			var userService = OneDev.getInstance(UserService.class);
			participants.remove(userService.getSystem());
			participants.remove(userService.getUnknown());
		}
		return new ArrayList<>(participants);
	}

}
