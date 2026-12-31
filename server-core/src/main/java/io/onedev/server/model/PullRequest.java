package io.onedev.server.model;

import static com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY;
import static io.onedev.server.model.AbstractEntity.PROP_NUMBER;
import static io.onedev.server.model.PullRequest.PROP_CLOSE_DAY;
import static io.onedev.server.model.PullRequest.PROP_CLOSE_MONTH;
import static io.onedev.server.model.PullRequest.PROP_CLOSE_WEEK;
import static io.onedev.server.model.PullRequest.PROP_COMMENT_COUNT;
import static io.onedev.server.model.PullRequest.PROP_CONFUSED_COUNT;
import static io.onedev.server.model.PullRequest.PROP_EYES_COUNT;
import static io.onedev.server.model.PullRequest.PROP_HEART_COUNT;
import static io.onedev.server.model.PullRequest.PROP_SMILE_COUNT;
import static io.onedev.server.model.PullRequest.PROP_STATUS;
import static io.onedev.server.model.PullRequest.PROP_SUBMIT_DATE;
import static io.onedev.server.model.PullRequest.PROP_SUBMIT_DAY;
import static io.onedev.server.model.PullRequest.PROP_SUBMIT_MONTH;
import static io.onedev.server.model.PullRequest.PROP_SUBMIT_WEEK;
import static io.onedev.server.model.PullRequest.PROP_TADA_COUNT;
import static io.onedev.server.model.PullRequest.PROP_THUMBS_DOWN_COUNT;
import static io.onedev.server.model.PullRequest.PROP_THUMBS_UP_COUNT;
import static io.onedev.server.model.PullRequest.PROP_TICK_COUNT;
import static io.onedev.server.model.PullRequest.PROP_TITLE;
import static io.onedev.server.model.PullRequest.PROP_UUID;
import static io.onedev.server.model.User.Type.AI;
import static io.onedev.server.model.support.TimeGroups.PROP_DAY;
import static io.onedev.server.model.support.TimeGroups.PROP_MONTH;
import static io.onedev.server.model.support.TimeGroups.PROP_WEEK;
import static io.onedev.server.model.support.pullrequest.MergeStrategy.CREATE_MERGE_COMMIT;
import static io.onedev.server.model.support.pullrequest.MergeStrategy.CREATE_MERGE_COMMIT_IF_NECESSARY;
import static io.onedev.server.model.support.pullrequest.MergeStrategy.SQUASH_SOURCE_BRANCH_COMMITS;
import static io.onedev.server.search.entity.EntitySort.Direction.DESCENDING;
import static io.onedev.server.web.translation.Translation._T;
import static java.lang.ThreadLocal.withInitial;

import java.io.Serial;
import java.io.Serializable;
import java.text.MessageFormat;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import jakarta.persistence.*;

import org.apache.commons.lang3.StringUtils;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.revwalk.RevCommit;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.collection.spi.PersistentCollection;
import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.base.Preconditions;
import com.google.common.collect.Lists;

import io.onedev.server.OneDev;
import io.onedev.server.attachment.AttachmentStorageSupport;
import io.onedev.server.entityreference.EntityReference;
import io.onedev.server.entityreference.PullRequestReference;
import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.exception.UnrelatedPullRequestHistoryException;
import io.onedev.server.git.GitUtils;
import io.onedev.server.git.pullrequest.ComparisonBase;
import io.onedev.server.git.service.CommitMessageError;
import io.onedev.server.git.service.GitService;
import io.onedev.server.model.support.EntityWatch;
import io.onedev.server.model.support.LabelSupport;
import io.onedev.server.model.support.LastActivity;
import io.onedev.server.model.support.ProjectBelonging;
import io.onedev.server.model.support.TimeGroups;
import io.onedev.server.model.support.code.BranchProtection;
import io.onedev.server.model.support.code.BuildRequirement;
import io.onedev.server.model.support.code.ConventionalCommitChecker;
import io.onedev.server.model.support.pullrequest.AutoMerge;
import io.onedev.server.model.support.pullrequest.MergePreview;
import io.onedev.server.model.support.pullrequest.MergeStrategy;
import io.onedev.server.rest.annotation.Api;
import io.onedev.server.search.entity.SortField;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.service.UserService;
import io.onedev.server.util.BranchSemantic;
import io.onedev.server.util.HierarchicalContext;
import io.onedev.server.util.ProjectAndBranch;
import io.onedev.server.util.ProjectScopedBranch;
import io.onedev.server.web.asset.emoji.Emojis;
import io.onedev.server.web.util.PullRequestAware;
import io.onedev.server.web.util.TextUtils;
import io.onedev.server.xodus.VisitInfoService;

@Entity
@Table(
		indexes={
				@Index(columnList=PROP_TITLE), @Index(columnList=PROP_UUID), 
				@Index(columnList=PROP_NUMBER), @Index(columnList="targetProject_id"),
				@Index(columnList="targetProject_id, " + PROP_STATUS),
				@Index(columnList=PROP_SUBMIT_DATE), @Index(columnList= LastActivity.COLUMN_DATE), 
				@Index(columnList="sourceProject_id"), @Index(columnList="submitter_id"),
				@Index(columnList=AutoMerge.COLUMN_USER),
				@Index(columnList=MergePreview.COLUMN_HEAD_COMMIT_HASH), @Index(columnList=PROP_SUBMIT_MONTH), 
				@Index(columnList=PROP_SUBMIT_WEEK), @Index(columnList=PROP_SUBMIT_DAY), 
				@Index(columnList=PROP_CLOSE_MONTH), @Index(columnList=PROP_CLOSE_WEEK), 
				@Index(columnList=PROP_CLOSE_DAY), @Index(columnList=PROP_STATUS), 
				@Index(columnList=PROP_THUMBS_UP_COUNT), @Index(columnList=PROP_THUMBS_DOWN_COUNT),
				@Index(columnList=PROP_SMILE_COUNT), @Index(columnList=PROP_TADA_COUNT),
				@Index(columnList=PROP_CONFUSED_COUNT), @Index(columnList=PROP_HEART_COUNT),
				@Index(columnList=PROP_EYES_COUNT),
				@Index(columnList=PROP_TICK_COUNT),
				@Index(columnList=PROP_COMMENT_COUNT), @Index(columnList="numberScope_id")},
		uniqueConstraints={@UniqueConstraint(columnNames={"numberScope_id", PROP_NUMBER})})
//use dynamic update in order not to overwrite other edits while background threads change update date
@DynamicUpdate
public class PullRequest extends ProjectBelonging 
		implements AttachmentStorageSupport, LabelSupport<PullRequestLabel> {

	@Serial
	private static final long serialVersionUID = 1L;
		
	public static final int MAX_TITLE_LEN = 255;
	
	public static final int MAX_DESCRIPTION_LEN = 100000;

	public static final String NAME_STATUS = "Status";
	
	public static final String NAME_TARGET_PROJECT = "Target Project";
	
	public static final String PROP_TARGET_PROJECT = "targetProject";
	
	public static final String NAME_TARGET_BRANCH = "Target Branch";
	
	public static final String PROP_TARGET_BRANCH = "targetBranch";
	
	public static final String NAME_SOURCE_PROJECT = "Source Project";
	
	public static final String PROP_SOURCE_PROJECT = "sourceProject";
	
	public static final String NAME_SOURCE_BRANCH = "Source Branch";
	
	public static final String PROP_SOURCE_BRANCH = "sourceBranch";
	
	public static final String PROP_BUILD_COMMIT_HASH = "buildCommitHash";
	
	public static final String NAME_TITLE = "Title";
	
	public static final String PROP_TITLE = "title";

	public static final String PROP_WORK_IN_PROGRESS = "workInProgress";
	
	public static final String NAME_LABEL = "Label";
	
	public static final String NAME_DESCRIPTION = "Description";
	
	public static final String PROP_DESCRIPTION = "description";
	
	public static final String NAME_COMMENT = "Comment";
	
	public static final String NAME_COMMENT_COUNT = "Comment Count";
	
	public static final String PROP_COMMENT_COUNT = "commentCount";

	public static final String NAME_THUMBS_UP_COUNT = "Reaction: Thumbs Up Count";

	public static final String PROP_THUMBS_UP_COUNT = "thumbsUpCount";

	public static final String NAME_THUMBS_DOWN_COUNT = "Reaction: Thumbs Down Count";

	public static final String PROP_THUMBS_DOWN_COUNT = "thumbsDownCount";

	public static final String NAME_SMILE_COUNT = "Reaction: Smile Count";

	public static final String PROP_SMILE_COUNT = "smileCount";

	public static final String NAME_TADA_COUNT = "Reaction: Tada Count";

	public static final String PROP_TADA_COUNT = "tadaCount";

	public static final String NAME_CONFUSED_COUNT = "Reaction: Confused Count";

	public static final String PROP_CONFUSED_COUNT = "confusedCount";

	public static final String NAME_HEART_COUNT = "Reaction: Heart Count";

	public static final String PROP_HEART_COUNT = "heartCount";

	public static final String NAME_EYES_COUNT = "Reaction: Eyes Count";
	
	public static final String PROP_EYES_COUNT = "eyesCount";

	public static final String NAME_TICK_COUNT = "Reaction: Tick Count";
	
	public static final String PROP_TICK_COUNT = "tickCount";

	public static final String PROP_SUBMITTER = "submitter";
	
	public static final String NAME_SUBMIT_DATE = "Submit Date";
	
	public static final String PROP_SUBMIT_DATE = "submitDate";
	
	public static final String NAME_LAST_ACTIVITY_DATE = "Last Activity Date";
	
	public static final String PROP_LAST_ACTIVITY = "lastActivity";
	
	public static final String NAME_CLOSE_DATE = "Close Date";
	
	public static final String PROP_CLOSE_DATE = "closeDate";
	
	public static final String NAME_MERGE_STRATEGY = "Merge Strategy";
	
	public static final String PROP_MERGE_STRATEGY = "mergeStrategy";
	
	public static final String PROP_STATUS = "status";
	
	public static final String PROP_MERGE_PREVIEW = "mergePreview";
	
	public static final String PROP_UUID = "uuid";
	
	public static final String PROP_DURATION = "duration";

	public static final String PROP_SUBMIT_TIME_GROUPS = "submitTimeGroups";
	
	public static final String PROP_CLOSE_TIME_GROUPS = "closeTimeGroups";
	
	public static final String PROP_SUBMIT_MONTH = "submitMonth";

	public static final String PROP_SUBMIT_WEEK = "submitWeek";

	public static final String PROP_SUBMIT_DAY = "submitDay";
	
	public static final String PROP_CLOSE_MONTH = "closeMonth";

	public static final String PROP_CLOSE_WEEK = "closeWeek";

	public static final String PROP_CLOSE_DAY = "closeDay";
	
	public static final String REFS_PREFIX = "refs/pulls/";

	private static final int MAX_RECONCILIATION_ERROR_LEN = 1024;

	private static final List<String> CONVENTIONAL_COMMIT_TYPES = List.of(
		"feat", "fix", "docs", "style", "refactor", "perf", "test", "build", "ci", "chore", "revert");

	public static final List<String> QUERY_FIELDS = Lists.newArrayList(
			NAME_NUMBER, NAME_TITLE, NAME_TARGET_PROJECT, NAME_TARGET_BRANCH, 
			NAME_SOURCE_PROJECT, NAME_SOURCE_BRANCH, NAME_LABEL, NAME_DESCRIPTION, 
			NAME_COMMENT, NAME_SUBMIT_DATE, NAME_LAST_ACTIVITY_DATE, NAME_CLOSE_DATE, 
			NAME_MERGE_STRATEGY, NAME_COMMENT_COUNT, NAME_THUMBS_UP_COUNT, NAME_THUMBS_DOWN_COUNT, 
			NAME_SMILE_COUNT, NAME_TADA_COUNT, 			NAME_CONFUSED_COUNT, NAME_HEART_COUNT, 
			NAME_EYES_COUNT, NAME_TICK_COUNT);

	public static final Map<String, SortField<PullRequest>> SORT_FIELDS = new LinkedHashMap<>();
	static {
		SORT_FIELDS.put(NAME_SUBMIT_DATE, new SortField<>(PROP_SUBMIT_DATE, DESCENDING));
		SORT_FIELDS.put(NAME_CLOSE_DATE, new SortField<>(PROP_CLOSE_DATE, DESCENDING));
		SORT_FIELDS.put(NAME_LAST_ACTIVITY_DATE, new SortField<>(PROP_LAST_ACTIVITY + "." + LastActivity.PROP_DATE, DESCENDING));
		SORT_FIELDS.put(NAME_NUMBER, new SortField<>(PROP_NUMBER));
		SORT_FIELDS.put(NAME_STATUS, new SortField<>(PROP_STATUS));
		SORT_FIELDS.put(NAME_TARGET_PROJECT, new SortField<>(PROP_TARGET_PROJECT));
		SORT_FIELDS.put(NAME_TARGET_BRANCH, new SortField<>(PROP_TARGET_BRANCH));
		SORT_FIELDS.put(NAME_SOURCE_PROJECT, new SortField<>(PROP_SOURCE_PROJECT));
		SORT_FIELDS.put(NAME_SOURCE_BRANCH, new SortField<>(PROP_SOURCE_BRANCH));
		SORT_FIELDS.put(NAME_COMMENT_COUNT, new SortField<>(PROP_COMMENT_COUNT, DESCENDING));
		SORT_FIELDS.put(NAME_THUMBS_UP_COUNT, new SortField<>(PROP_THUMBS_UP_COUNT, DESCENDING));
		SORT_FIELDS.put(NAME_THUMBS_DOWN_COUNT, new SortField<>(PROP_THUMBS_DOWN_COUNT, DESCENDING));
		SORT_FIELDS.put(NAME_SMILE_COUNT, new SortField<>(PROP_SMILE_COUNT, DESCENDING));
		SORT_FIELDS.put(NAME_TADA_COUNT, new SortField<>(PROP_TADA_COUNT, DESCENDING));
		SORT_FIELDS.put(NAME_CONFUSED_COUNT, new SortField<>(PROP_CONFUSED_COUNT, DESCENDING));
		SORT_FIELDS.put(NAME_HEART_COUNT, new SortField<>(PROP_HEART_COUNT, DESCENDING));
		SORT_FIELDS.put(NAME_EYES_COUNT, new SortField<>(PROP_EYES_COUNT, DESCENDING));
		SORT_FIELDS.put(NAME_TICK_COUNT, new SortField<>(PROP_TICK_COUNT, DESCENDING));
	}
	
	private static ThreadLocal<Stack<PullRequest>> stack = withInitial(Stack::new);
	
	public enum Status {
		OPEN, MERGED, DISCARDED;
		
		@Override
		public String toString() {
			return TextUtils.getDisplayValue(this);
		}
		
	}
	
	@Column(nullable=false)
	private Status status = Status.OPEN;
	
	@Api(order=100)
	@Column(nullable=false, length=MAX_TITLE_LEN)
	private String title;

	private boolean workInProgress;
	
	@Column(length=MAX_DESCRIPTION_LEN)
	@Api(description = "May be empty")
	private String description;
	
	@ManyToOne(fetch=FetchType.LAZY)
	@JoinColumn(nullable=false)
	private User submitter;
	
	@ManyToOne(fetch=FetchType.LAZY)
	@JoinColumn(nullable=false)
	private Project numberScope;
	
	@ManyToOne(fetch=FetchType.LAZY)
	@JoinColumn(nullable=false)
	private Project targetProject;
	
	@Column(nullable=false)
	private String targetBranch;

	@ManyToOne(fetch=FetchType.LAZY)
	@Api(description = "Null if source project is deleted")
	private Project sourceProject;
	
	@Column(nullable=false)
	private String sourceBranch;

	@Column
	private String buildCommitHash;

	@Lob
	private HashSet<ProjectScopedBranch> buildCommitContributingBranches;
		
	@JsonIgnore
	@Embedded
	private MergePreview mergePreview;
	
	@Column(nullable=false)
	private Date submitDate = new Date();
	
	private Date closeDate;
	
	private Long duration;

	@Embedded
	@AttributeOverrides({
			@AttributeOverride(name= PROP_MONTH, column=@Column(name= PROP_SUBMIT_MONTH)),
			@AttributeOverride(name= PROP_WEEK, column=@Column(name= PROP_SUBMIT_WEEK)),
			@AttributeOverride(name= PROP_DAY, column=@Column(name= PROP_SUBMIT_DAY))})
	private TimeGroups submitTimeGroups;
	
	@Embedded
	@AttributeOverrides({
			@AttributeOverride(name= PROP_MONTH, column=@Column(name= PROP_CLOSE_MONTH)),
			@AttributeOverride(name= PROP_WEEK, column=@Column(name= PROP_CLOSE_WEEK)),
			@AttributeOverride(name= PROP_DAY, column=@Column(name= PROP_CLOSE_DAY))})
	private TimeGroups closeTimeGroups;
	
	@Column(nullable=false)
	private MergeStrategy mergeStrategy;
	
	@Column(nullable=false)
	private String uuid = UUID.randomUUID().toString();
	
	private long number;
	
	private int commentCount;
	
	private int thumbsUpCount;

	private int thumbsDownCount;
	
	private int smileCount;
	
	private int tadaCount;
	
	private int confusedCount;
	
	private int heartCount;

	private int eyesCount;

	private int tickCount;

	@JsonProperty(access = READ_ONLY)
	private int descriptionRevisionCount;

	@Embedded
	private LastActivity lastActivity;

	@Embedded
	private AutoMerge autoMerge = new AutoMerge();
	
	@Column(name="CODE_COMMENTS_UPDT")
	private Date codeCommentsUpdateDate;
	
	@Column(length=MAX_RECONCILIATION_ERROR_LEN)
	private String reconciliationError;
	
	@OneToMany(mappedBy="request", cascade=CascadeType.REMOVE)
	private Collection<PullRequestLabel> labels = new ArrayList<>();
	
	@OneToMany(mappedBy="request", cascade=CascadeType.REMOVE)
	private Collection<PullRequestUpdate> updates = new ArrayList<>();

	@OneToMany(mappedBy="request", cascade=CascadeType.REMOVE)
	private Collection<PullRequestReview> reviews = new ArrayList<>();
	
	@OneToMany(mappedBy="request", cascade=CascadeType.REMOVE)
	private Collection<PullRequestAssignment> assignments = new ArrayList<>();
	
	@OneToMany(mappedBy="request", cascade=CascadeType.REMOVE)
	private Collection<Build> builds = new ArrayList<>();
	
	@OneToMany(mappedBy="request", cascade=CascadeType.REMOVE)
	private Collection<PullRequestComment> comments = new ArrayList<>();

	@OneToMany(mappedBy="request")
	private Collection<Workspace> workspaces = new ArrayList<>();

	@OneToMany(mappedBy="request", cascade=CascadeType.REMOVE)
	private Collection<PullRequestChange> changes = new ArrayList<>();
	
	@OneToMany(mappedBy="request", cascade=CascadeType.REMOVE)
	private Collection<PullRequestWatch> watches = new ArrayList<>();

	@OneToMany(mappedBy="request", cascade=CascadeType.REMOVE)
	private Collection<PullRequestMention> mentions = new ArrayList<>();
	
	@OneToMany(mappedBy="request")
	private Collection<CodeComment> codeComments = new ArrayList<>();
	
	@OneToMany(mappedBy="request", cascade=CascadeType.REMOVE)
	private Collection<PendingSuggestionApply> pendingSuggestionApplies = new ArrayList<>();
	
	@OneToMany(mappedBy="request", cascade=CascadeType.REMOVE)
	private Collection<PullRequestReaction> reactions = new ArrayList<>();

	@OneToMany(mappedBy="request", cascade=CascadeType.REMOVE)
	private Collection<PullRequestDescriptionRevision> descriptionRevisions = new ArrayList<>();

	private transient boolean draftPrepared;

	private transient Boolean mergedIntoTarget;

	private transient Boolean sourceOutdated;

	private transient PullRequestUpdate prefetchedLatestUpdate;

	private transient List<PullRequestUpdate> sortedUpdates;

	private transient List<RevCommit> commits;

	private transient Map<PullRequestUpdate, List<RevCommit>> commitsByUpdate;

	private transient Collection<Long> fixedIssueIds;
	
	private transient Collection<User> participants;

	private transient BuildRequirement buildRequirement;
	
	private transient Collection<Build> currentBuilds;
	
	private transient Collection<User> assignees;
	
	private transient Optional<CommitMessageError> sourceCommitMessageErrorOpt;

	private transient Collection<String> violatedFileTypes;

	@PostLoad
	private void clearCachedChecks() {
		prefetchedLatestUpdate = null;
		sortedUpdates = null;
		mergedIntoTarget = null;
		participants = null;
		assignees = null;
		sourceOutdated = null;
		commits = null;
		commitsByUpdate = null;
		fixedIssueIds = null;
		buildRequirement = null;
		currentBuilds = null;
		sourceCommitMessageErrorOpt = null;
		violatedFileTypes = null;
	}

	public String getTitle() {
		return title;
	}

	public void setTitle(String title) {
		this.title = StringUtils.abbreviate(title, MAX_TITLE_LEN);
	}

	public String getDescription() {
		return description;
	}

	public void setDescription(String description) {
		this.description = StringUtils.abbreviate(description, MAX_DESCRIPTION_LEN);
	}
	
	/**
	 * Get the user submitting the pull request.
	 * 
	 * @return
	 * 			the user submitting the pull request
	 */
	public User getSubmitter() {
		return submitter;
	}

	public void setSubmitter(User submitter) {
		this.submitter = submitter;
	}

	public Project getNumberScope() {
		return numberScope;
	}

	public void setNumberScope(Project numberScope) {
		this.numberScope = numberScope;
	}

	public Project getTargetProject() {
		return targetProject;
	}
	
	public ProjectAndBranch getTarget() {
		return new ProjectAndBranch(getTargetProject(), getTargetBranch());
	}
	
	public void setTarget(ProjectAndBranch target) {
		setTargetProject(target.getProject());
		setTargetBranch(target.getBranch());
	}
	
	public void setSource(ProjectAndBranch source) {
		setSourceProject(source.getProject());
		setSourceBranch(source.getBranch());
	}
	
	public void setTargetProject(Project targetProject) {
		this.targetProject = targetProject;
	}

	public String getTargetBranch() {
		return targetBranch;
	}

	public void setTargetBranch(String targetBranch) {
		this.targetBranch = targetBranch;
		invalidateGitState();
	}

	@Nullable
	public Project getSourceProject() {
		return sourceProject;
	}

	public void setSourceProject(Project sourceProject) {
		this.sourceProject = sourceProject;
	}

	public String getSourceBranch() {
		return sourceBranch;
	}

	public Set<ProjectScopedBranch> getSourceAndTargetBranches() {
		return Set.of(new ProjectScopedBranch(getSourceProject(), getSourceBranch()),
				new ProjectScopedBranch(getTargetProject(), getTargetBranch()));
	}

	public void setSourceBranch(String sourceBranch) {
		this.sourceBranch = sourceBranch;
	}

	@Nullable
	public ProjectAndBranch getSource() {
		Project sourceProject = getSourceProject();
		if (sourceProject != null)
			return new ProjectAndBranch(sourceProject, getSourceBranch());
		else
			return null;
	}
	
	public String getTargetRef() {
		return GitUtils.branch2ref(getTargetBranch());
	}
	
	public String getSourceRef() {
		return GitUtils.branch2ref(getSourceBranch());
	}

	@Nullable
	public String getBuildCommitHash() {
		return buildCommitHash;
	}

	public void setBuildCommitHash(@Nullable String buildCommitHash) {
		setBuildCommit(buildCommitHash, null);
	}

	public @Nullable Set<ProjectScopedBranch> getBuildCommitContributingBranches() {
		return buildCommitContributingBranches != null ? Collections.unmodifiableSet(buildCommitContributingBranches) : null;
	}

	public void setBuildCommit(@Nullable String buildCommitHash, @Nullable Set<ProjectScopedBranch> contributingBranches) {
		this.buildCommitHash = buildCommitHash;
		this.buildCommitContributingBranches = contributingBranches != null ? new HashSet<>(contributingBranches) : null;
		currentBuilds = null;
	}

	public boolean matchesBuildCommit(@Nullable String commitHash, @Nullable Set<ProjectScopedBranch> contributingBranches) {
		return Objects.equals(buildCommitHash, commitHash)
				&& Objects.equals(buildCommitContributingBranches, contributingBranches);
	}

	@Override
	public Collection<PullRequestLabel> getLabels() {
		return labels;
	}

	public void setLabels(Collection<PullRequestLabel> labels) {
		this.labels = labels;
	}

	public Collection<PullRequestUpdate> getUpdates() {
		return updates;
	}
	
	public void setUpdates(Collection<PullRequestUpdate> updates) {
		this.updates = updates;
		clearCachedChecks();
	}
	
	public Collection<PullRequestComment> getComments() {
		return comments;
	}

	public void setComments(Collection<PullRequestComment> comments) {
		this.comments = comments;
	}

	public Collection<PullRequestChange> getChanges() {
		return changes;
	}

	public void setChanges(Collection<PullRequestChange> changes) {
		this.changes = changes;
	}

	public Collection<Workspace> getWorkspaces() {
		return workspaces;
	}

	public void setWorkspaces(Collection<Workspace> workspaces) {
		this.workspaces = workspaces;
	}

	public Collection<PullRequestReaction> getReactions() {
		return reactions;
	}

	public void setReactions(Collection<PullRequestReaction> reactions) {
		this.reactions = reactions;
	}
	public Collection<PullRequestMention> getMentions() {
		return mentions;
	}

	public void setMentions(Collection<PullRequestMention> mentions) {
		this.mentions = mentions;
	}

	@Override
	public Collection<PullRequestWatch> getWatches() {
		return watches;
	}

	public void setWatches(Collection<PullRequestWatch> watches) {
		this.watches = watches;
	}

	@Override
	public EntityWatch getWatch(User user, boolean createIfNotExist) {
		if (createIfNotExist) {
			PullRequestWatch watch = (PullRequestWatch) super.getWatch(user, false);
			if (watch == null) {
				watch = new PullRequestWatch();
				watch.setRequest(this);
				watch.setUser(user);
				getWatches().add(watch);
			}
			return watch;
		} else {
			return super.getWatch(user, false);
		}
	}
	
	public Collection<CodeComment> getCodeComments() {
		return codeComments;
	}

	public void setCodeComments(Collection<CodeComment> codeComments) {
		this.codeComments = codeComments;
	}

	public List<CodeComment> getVisibleCodeComments(@Nullable User user) {
		return getCodeComments().stream().filter(it -> it.isVisibleTo(user))
				.sorted(Comparator.comparing(CodeComment::getCreateDate)).toList();
	}

	public Collection<PendingSuggestionApply> getPendingSuggestionApplies() {
		return pendingSuggestionApplies;
	}

	public void setPendingSuggestionApplies(Collection<PendingSuggestionApply> pendingSuggestionApplies) {
		this.pendingSuggestionApplies = pendingSuggestionApplies;
	}

	public Status getStatus() {
		return status;
	}

	public void setStatus(Status status) {
		this.status = status;
	}

	public boolean isOpen() {
		return status == Status.OPEN;
	}
	
	/**
	 * Returns the stored merge preview, which may be outdated.
	 * Use {@link #getCurrentMergePreview()} to check freshness.
	 */
	@Nullable
	public MergePreview getMergePreview() {
		return mergePreview;
	}
	
	public void setMergePreview(MergePreview mergePreview) {
		this.mergePreview = mergePreview;
	}

	/**
	 * Returns the current merge preview, or {@code null} if it is missing or outdated.
	 * For closed pull requests, returns the stored preview without checking freshness.
	 */
	@Nullable
	public MergePreview getCurrentMergePreview() {
		if (!isOpen() || mergePreview == null)
			return mergePreview;
		if (isNew())
			return mergePreview.isUpToDate(this) ? mergePreview : null;
		return getPullRequestService().getCurrentMergePreview(this);
	}
	
	/** Updates in ID order, shared by all update links rendered for this request. */
	public List<PullRequestUpdate> getSortedUpdates() {
		if (sortedUpdates == null || sortedUpdates.size() != updates.size())
			sortedUpdates = updates.stream().sorted().toList();
		return sortedUpdates;
	}

	public List<PullRequestReview> getSortedReviews() {
		List<PullRequestReview> sortedReviews = new ArrayList<>(getReviews());
		Collections.sort(sortedReviews, new Comparator<PullRequestReview>() {

			@Override
			public int compare(PullRequestReview o1, PullRequestReview o2) {
				if (o1.getId() != null && o2.getId() != null)
					return o1.getId().compareTo(o2.getId());
				else
					return 0;
			}
			
		});
		return sortedReviews;
	}
	
	public MergeStrategy getMergeStrategy() {
		return mergeStrategy;
	}

	public void setMergeStrategy(MergeStrategy mergeStrategy) {
		this.mergeStrategy = mergeStrategy;
		sourceCommitMessageErrorOpt = null;
	}

	public PullRequestUpdate getLatestUpdate() {
		if (prefetchedLatestUpdate != null && canUsePrefetchedUpdate())
			return prefetchedLatestUpdate;
		return Collections.max(getUpdates());
	}

	private boolean canUsePrefetchedUpdate() {
		return updates instanceof PersistentCollection<?> collection
				&& !collection.wasInitialized() && !collection.hasQueuedOperations();
	}

	public boolean needsLatestUpdatePrefetch() {
		return prefetchedLatestUpdate == null && canUsePrefetchedUpdate();
	}

	public void cacheLatestUpdate(PullRequestUpdate update) {
		prefetchedLatestUpdate = update;
	}

	public String getMergeRef() {
		Preconditions.checkNotNull(getId());
		return PullRequest.REFS_PREFIX + getNumber() + "/merge";
	}

	public Set<ProjectScopedBranch> getContributingBranchesForCommit(ObjectId commitId) {
		Set<ProjectScopedBranch> branches = null;
		if (commitId.name().equals(buildCommitHash))
			branches = getBuildCommitContributingBranches();
		else if (mergePreview != null && commitId.name().equals(mergePreview.getMergeCommitHash()))
			branches = mergePreview.getContributingBranches();
		Preconditions.checkArgument(branches != null && !branches.isEmpty(),
				"No contributing branches recorded for pull request commit %s", commitId.name());
		return branches;
	}

	public String getBuildRef() {
		Preconditions.checkNotNull(getId());
		return PullRequest.REFS_PREFIX + getNumber() + "/build";
	}
	
	public String getHeadRef() {
		Preconditions.checkNotNull(getId());
		return PullRequest.REFS_PREFIX + getNumber() + "/head";
	}
	
	public Date getSubmitDate() {
		return submitDate;
	}

	public void setSubmitDate(Date submitDate) {
		this.submitDate = submitDate;
		submitTimeGroups = TimeGroups.of(submitDate);
	}

	public Date getCloseDate() {
		return closeDate;
	}

	public void setCloseDate(Date closeDate) {
		this.closeDate = closeDate;
		closeTimeGroups = TimeGroups.of(closeDate);
		duration = closeDate.getTime() - submitDate.getTime();
	}

	public Long getDuration() {
		return duration;
	}

	public void setDuration(Long duration) {
		this.duration = duration;
	}

	public Collection<PullRequestReview> getReviews() {
		return reviews;
	}
	
	public void setReviews(Collection<PullRequestReview> reviews) {
		this.reviews = reviews;
	}

	public Collection<PullRequestAssignment> getAssignments() {
		return assignments;
	}

	public void setAssignments(Collection<PullRequestAssignment> assignments) {
		this.assignments = assignments;
	}
	
	public Collection<User> getAssignees() {
		if (assignees == null) 
			assignees = getAssignments().stream().map(it->it.getUser()).collect(Collectors.toSet());
		return assignees;
	}

	public Collection<Build> getBuilds() {
		return builds;
	}

	public void setBuilds(Collection<Build> builds) {
		this.builds = builds;
		currentBuilds = null;
	}
	
	public boolean isCurrentBuild(Build build) {
		return matchesBuildCommit(build.getCommitHash(), build.getContributingBranches());
	}

	public Collection<Build> getCurrentBuilds() {
		if (currentBuilds == null) {
			currentBuilds = builds.stream()
						.filter(this::isCurrentBuild)
						.collect(Collectors.toList());
		} 
		return currentBuilds;
	}

	public String getUUID() {
		return uuid;
	}

	public void setUUID(String uuid) {
		this.uuid = uuid;
	}
	
	public long getNumber() {
		return number;
	}

	public void setNumber(long number) {
		this.number = number;
	}

	public int getCommentCount() {
		return commentCount;
	}

	public void setCommentCount(int commentCount) {
		this.commentCount = commentCount;
	}

	public LastActivity getLastActivity() {
		return lastActivity;
	}

	public void setLastActivity(LastActivity lastActivity) {
		this.lastActivity = lastActivity;
	}

	public AutoMerge getAutoMerge() {
		return autoMerge;
	}

	public void setAutoMerge(AutoMerge autoMerge) {
		this.autoMerge = autoMerge;
	}

	@Nullable
	public Date getCodeCommentsUpdateDate() {
		return codeCommentsUpdateDate;
	}

	public void setCodeCommentsUpdateDate(Date codeCommentsUpdateDate) {
		this.codeCommentsUpdateDate = codeCommentsUpdateDate;
	}

	@Nullable
	public String getReconciliationError() {
		return reconciliationError;
	}

	public void setReconciliationError(@Nullable String reconciliationError) {
		if (reconciliationError != null)
			reconciliationError = StringUtils.abbreviate(reconciliationError, MAX_RECONCILIATION_ERROR_LEN);
		this.reconciliationError = reconciliationError;
	}

	public boolean isVisitedAfter(Date date) {
		User user = SecurityUtils.getAuthUser();
		if (user != null) {
			Date visitDate = OneDev.getInstance(VisitInfoService.class).getPullRequestVisitDate(user, this);
			return visitDate != null && visitDate.getTime()>date.getTime();
		} else {
			return true;
		}
	}
	
	public boolean isCodeCommentsVisitedAfter(Date date) {
		User user = SecurityUtils.getAuthUser();
		if (user != null) {
			Date visitDate = OneDev.getInstance(VisitInfoService.class).getPullRequestCodeCommentsVisitDate(user, this);
			return visitDate != null && visitDate.getTime()>date.getTime();
		} else {
			return true;
		}
	}
	
	public boolean isMerged() {
		return status == Status.MERGED;
	}
	
	public boolean isDiscarded() {
		return status == Status.DISCARDED;
	}
	
	public boolean isMergedIntoTarget() {
		if (mergedIntoTarget == null) { 
			mergedIntoTarget = getGitService().isMergedInto(getTargetProject(), 
					null, ObjectId.fromString(getLatestUpdate().getHeadCommitHash()), 
					getTarget().getObjectId());
		}
		return mergedIntoTarget;
	}

	public boolean isDraftPrepared() {
		return draftPrepared;
	}

	public void setDraftPrepared(boolean draftPrepared) {
		this.draftPrepared = draftPrepared;
	}

	public boolean isSourceOutdated() {
		if (sourceOutdated == null) {
			var sourceHead = getLatestUpdate().getHeadCommitId();
			var targetHead = getTarget().getObjectId();
			var project = getTargetProject();
			var gitService = getGitService();
			sourceOutdated = !gitService.isMergedInto(project, null, targetHead, sourceHead)
					|| isSourceOutdatedAfterTargetReset(targetHead);
		}
		return sourceOutdated;
	}

	/** Check a source known to contain the target. A reset may have left a former target as comparison base. */
	public boolean isSourceOutdatedAfterTargetReset(ObjectId targetHead) {
		var base = getComparisonBase();
		return !base.clean() || (!base.commit().equals(targetHead)
				&& !getGitService().isPullRequestSourceTreeUpToDate(getTargetProject(), base.commit(),
				getLatestUpdate().getHeadCommitId(), targetHead));
	}
	
	@Nullable
	public ObjectId getSourceHead() {
		ProjectAndBranch projectAndBranch = getSource();
		if (projectAndBranch != null)
			return projectAndBranch.getObjectId(false);
		else
			return null;
	}
	
	@Nullable
	public PullRequestReview getReview(User user) {
		for (PullRequestReview review: getReviews()) {
			if (review.getUser().equals(user))
				return review;
		}
		return null;
	}

	public boolean isReviewer(User user) {
		var review = getReview(user);
		return review != null && review.getStatus() != PullRequestReview.Status.EXCLUDED;
	}

	public ComparisonBase getComparisonBase() {
		return getComparisonBase(true);
	}

	@Nullable
	public ComparisonBase getComparisonBase(boolean mustRelated) {
		var comparisonBase = getLatestUpdate().getComparisonBase(getComparisonTarget());
		if (mustRelated)
			return Objects.requireNonNull(comparisonBase);
		else
			return comparisonBase;
	}

	private ObjectId getComparisonTarget() {
		return isMerged() && getMergePreview() != null ? getMergePreview().getLandingCommitId() : getTarget().getObjectId();
	}

	public Set<ObjectId> getTargetTips(PullRequestUpdate through, ObjectId target) {
		var tips = new LinkedHashSet<ObjectId>();
		tips.add(target);
		for (var update : getSortedUpdates()) {
			tips.add(update.getTargetHeadCommitId());
			if (update.equals(through))
				break;
		}
		return tips;
	}

	public List<RevCommit> getCommits() {
		if (commits == null) {
			commits = getGitService().getReachableCommits(
					getProject(),
					Set.of(getLatestUpdate().getHeadCommitId()),
					getTargetTips(getLatestUpdate(), getComparisonTarget()));
			Collections.reverse(commits);
		}
		return commits;
	}

	List<RevCommit> getCommits(PullRequestUpdate update) {
		if (commitsByUpdate == null)
			commitsByUpdate = groupCommitsByUpdate();
		return commitsByUpdate.computeIfAbsent(update, it -> {
			var updates = getSortedUpdates();
			int index = updates.indexOf(it);
			var excluded = getTargetTips(it, getComparisonTarget());
			if (index > 0)
				excluded.add(updates.get(index - 1).getHeadCommitId());
			var reachable = getGitService().getReachableCommits(getProject(), Set.of(it.getHeadCommitId()), excluded);
			var range = new ArrayList<>(getCommits());
			range.retainAll(new HashSet<>(reachable));
			return range;
		});
	}

	private Map<PullRequestUpdate, List<RevCommit>> groupCommitsByUpdate() {
		var groups = new HashMap<PullRequestUpdate, List<RevCommit>>();
		var updates = getSortedUpdates();
		var commits = getCommits();
		if (updates.size() == 1) {
			groups.put(updates.get(0), new ArrayList<>(commits));
			return groups;
		}

		Map<ObjectId, RevCommit> byId = new HashMap<>();
		for (var commit : commits)
			byId.put(commit, commit);
		Map<ObjectId, List<RevCommit>> groupByCommit = new HashMap<>();
		ObjectId previousHead = null;
		for (var update : updates) {
			var head = update.getHeadCommitId();
			// A historical head outside the current PR needs its original Git range.
			if (!byId.containsKey(head))
				return new HashMap<>();
			var group = new ArrayList<RevCommit>();
			groups.put(update, group);
			var pending = new ArrayDeque<ObjectId>();
			pending.push(head);
			boolean reachedPrevious = previousHead == null;
			while (!pending.isEmpty()) {
				var id = pending.pop();
				if (id.equals(previousHead))
					reachedPrevious = true;
				var commit = byId.get(id);
				if (commit != null && groupByCommit.putIfAbsent(id, group) == null)
					Collections.addAll(pending, commit.getParents());
			}
			// After a rewind or divergent push, a commit can belong to more than one update.
			if (!reachedPrevious)
				return new HashMap<>();
			previousHead = head;
		}
		for (var commit : commits)
			groupByCommit.get(commit).add(commit);
		return groups;
	}

	public PullRequestUpdate getUpdate(int updateNumber) {
		var updates = getSortedUpdates();
		if (updateNumber < 1 || updateNumber > updates.size())
			throw new NotAcceptableException("Invalid pull request update number: " + updateNumber);
		return updates.get(updateNumber - 1);
	}

	public int getUpdateNumber(PullRequestUpdate update) {
		return getSortedUpdates().indexOf(update) + 1;
	}

	/** One-based update number, or zero for the comparison base. */
	public int getUpdateNumberBefore(Date date) {
		var updates = getSortedUpdates();
		for (int i = updates.size(); i > 0; i--) {
			if (updates.get(i - 1).getDate().before(date))
				return i;
		}
		return 0;
	}

	/** Return the newest matching update number, or zero if the commit is not an update head. */
	public int getUpdateNumber(String headCommitHash) {
		return getUpdateNumber(getSortedUpdates(), headCommitHash);
	}

	private static int getUpdateNumber(List<PullRequestUpdate> updates, String headCommitHash) {
		for (int i = updates.size(); i > 0; i--) {
			if (updates.get(i - 1).getHeadCommitHash().equals(headCommitHash))
				return i;
		}
		return 0;
	}

	/** One-based update numbers in (sinceUpdate, untilUpdate]. A start of zero represents the PR base. */
	public record UpdateRange(int sinceUpdate, int untilUpdate) {}

	/** Resolve a stored comment to the newest matching heads. A zero old id denotes the PR base. */
	public UpdateRange getUpdateRange(String oldCommitHash, String newCommitHash) {
		var updates = getSortedUpdates();
		int untilUpdate = getUpdateNumber(updates, newCommitHash);
		if (untilUpdate == 0)
			throw new NotAcceptableException("New commit is not a pull request update head");
		if (oldCommitHash.equals(ObjectId.zeroId().name()))
			return new UpdateRange(0, untilUpdate);
		int sinceUpdate = getUpdateNumber(updates.subList(0, untilUpdate - 1), oldCommitHash);
		if (sinceUpdate == 0)
			throw new NotAcceptableException("Old commit must be all zeros or an earlier pull request update head");
		return new UpdateRange(sinceUpdate, untilUpdate);
	}

	/** Hashes for the comment context and the effective left side of the displayed diff. */
	public record UpdateComparison(String oldCommitHash, String newCommitHash, ComparisonBase base) implements Serializable {}

	public UpdateComparison getUpdateComparison(String oldCommitHash, String newCommitHash) {
		var range = getUpdateRange(oldCommitHash, newCommitHash);
		return getUpdateComparison(range.sinceUpdate(), range.untilUpdate());
	}

	public UpdateComparison getUpdateComparison(int sinceUpdate, int untilUpdate) {
		var updates = getSortedUpdates();
		if (sinceUpdate < 0 || untilUpdate <= sinceUpdate || untilUpdate > updates.size())
			throw new NotAcceptableException("Invalid pull request update range");

		var current = updates.get(untilUpdate - 1);
		// Only the full PR diff follows the live target. Keep an incremental comparison
		// reproducible when the target moves or another update becomes the latest.
		var base = sinceUpdate == 0 && untilUpdate == updates.size()
				? getComparisonBase(false)
				: current.getComparisonBase(current.getTargetHeadCommitId());
		if (base == null)
			throw new UnrelatedPullRequestHistoryException();
		if (sinceUpdate == 0)
			return new UpdateComparison(ObjectId.zeroId().name(), current.getHeadCommitHash(), base);

		var previous = updates.get(sinceUpdate - 1);
		var oldBase = previous.getComparisonBase(previous.getTargetHeadCommitId());
		var oldHead = previous.getHeadCommitId();
		ComparisonBase left;
		if (oldBase == null || !oldBase.clean() || !base.clean())
			left = new ComparisonBase(oldHead, false);
		else if (oldBase.commit().equals(base.commit()))
			left = new ComparisonBase(oldHead, true);
		else
			left = getGitService().getIncrementalComparisonBase(getProject(), oldBase.commit(), oldHead, base.commit());
		return new UpdateComparison(previous.getHeadCommitHash(), current.getHeadCommitHash(), left);
	}

	public Set<String> getRoles(User user) {
		var roles = new LinkedHashSet<String>();
		if (getSubmitter().equals(user))
			roles.add("submitter");
		if (isReviewer(user))
			roles.add("reviewer");
		if (getAssignees().contains(user))
			roles.add("assignee");
		return roles;
	}

	public List<User> getParticipants() {
		if (participants == null) {
			participants = new LinkedHashSet<>();
			participants.add(getSubmitter());
			for (PullRequestComment comment: getComments()) 
				participants.add(comment.getUser());
			for (PullRequestChange change: getChanges()) {
				if (change.getUser() != null)
					participants.add(change.getUser());
			}
			var userService = OneDev.getInstance(UserService.class);
			participants.remove(userService.getSystem());
			participants.remove(userService.getUnknown());
		}
		return new ArrayList<>(participants);
	}
	
	public boolean isCommitsMissing() {
		var checkObjs = new HashSet<ObjectId>();
		var targetCommitId = isMerged() && getMergePreview() != null ? getMergePreview().getLandingCommitId() : getTarget().getObjectId(false);
		if (targetCommitId == null)
			return true;
		checkObjs.add(targetCommitId);
		for (var update: getUpdates()) {
			checkObjs.add(update.getHeadCommitId());
			checkObjs.add(update.getTargetHeadCommitId());
		}
		return !getGitService().hasObjects(getProject(), checkObjs.toArray(new ObjectId[checkObjs.size()]));
	}

	/*
	 * Do not remove this method. Used in email notification templates
	 * @return
	 */
	public String getFQN() {
		return getReference().toString();
	}
	
	private GitService getGitService() {
		return OneDev.getInstance(GitService.class);
	}
	
	public static String getChangeObservable(Long requestId) {
		return PullRequest.class.getName() + ":" + requestId;
	}

	public static String getStackChangeObservable(Long requestId) {
		return getChangeObservable(requestId) + ":stack";
	}

	public Collection<PullRequestDescriptionRevision> getDescriptionRevisions() {
		return descriptionRevisions;
	}

	public void setDescriptionRevisions(Collection<PullRequestDescriptionRevision> descriptionRevisions) {
		this.descriptionRevisions = descriptionRevisions;
	}

	public int getDescriptionRevisionCount() {
		return descriptionRevisionCount;
	}

	public void setDescriptionRevisionCount(int descriptionRevisionCount) {
		this.descriptionRevisionCount = descriptionRevisionCount;
	}

	public Collection<Long> getFixedIssueIds() {
		if (fixedIssueIds == null) {
			fixedIssueIds = new HashSet<>();
			for (RevCommit commit: getCommits())
				fixedIssueIds.addAll(getProject().parseFixedIssueIds(commit.getFullMessage()));
			fixedIssueIds.addAll(getProject().parseFixedIssueIds(getTitle()));
			if (getDescription() != null)
				fixedIssueIds.addAll(getProject().parseFixedIssueIds(getDescription()));
		}
		return fixedIssueIds;
	}
	
	public boolean isAllReviewsApproved() {
		for (PullRequestReview review: getReviews()) {
			if (review.getStatus() != PullRequestReview.Status.APPROVED
					&& review.getStatus() != PullRequestReview.Status.EXCLUDED) { 
				return false;
			}
		}
		return true;
	}
	
	public boolean isBuildCommitOutdated() {
		var preview = getCurrentMergePreview();
		if (preview == null || preview.getMergeCommitHash() == null)
			return !matchesBuildCommit(null, null);
		return !matchesBuildCommit(preview.getMergeCommitHash(), preview.getContributingBranches());
	}
	
	public boolean isBuildRequirementSatisfied() {
		return isBuildRequirementSatisfied(getCurrentMergePreview());
	}

	private boolean isBuildRequirementSatisfied(@Nullable MergePreview preview) {
		BuildRequirement requirement = getBuildRequirement();
		if (requirement.isStrictMode() && !requirement.getRequiredJobs().isEmpty()
				&& (preview == null || preview.getMergeCommitHash() == null
				|| !matchesBuildCommit(preview.getMergeCommitHash(), preview.getContributingBranches())))
			return false;
		
		for (Build build: getCurrentBuilds()) {
			if (requirement.getRequiredJobs().contains(build.getJobName()) && build.getStatus() != Build.Status.SUCCESSFUL)
				return false;
		}
		
		return getCurrentBuilds().stream()
				.map(it -> it.getJobName())
				.collect(Collectors.toSet())
				.containsAll(requirement.getRequiredJobs());
	}
	
	public boolean isSignatureRequirementSatisfied() {
		return getProject().isCommitSignatureRequirementSatisfied(getSubmitter(), 
				getEffectiveTargetBranch(), getLatestUpdate().getHeadCommit());
	}
	
	@Override
	public Project getAttachmentProject() {
		return targetProject;
	}
	
	@Override
	public String getAttachmentGroup() {
		return uuid;
	}
	
	@Override
	public Project getProject() {
		return getTargetProject();
	}
	
	public EntityReference getReference() {
		return new PullRequestReference(getProject(), getNumber());
	}
	
	public static void push(PullRequest request) {
		stack.get().push(request);
	}

	public static void pop() {
		stack.get().pop();
	}
	
	@Nullable
	public static PullRequest get() {
		if (!stack.get().isEmpty()) { 
			return stack.get().peek();
		} else {
			var hierarchicalContext = HierarchicalContext.get();
			if (hierarchicalContext != null) {
				PullRequestAware pullRequestAware = hierarchicalContext.findData(PullRequestAware.class);
				if (pullRequestAware != null) 
					return pullRequestAware.getPullRequest();
			}
			return null;
		}
	}
	
	public String getEffectiveTargetBranch() {
		var project = getTargetProject();
		if (isOpen() && project.equals(getSourceProject())) {
			var trunks = project.getPullRequestTrunkBranches();
			if (!trunks.isEmpty() && !trunks.contains(getTargetBranch()))
				return getPullRequestService().getStackGraph(project).getEffectiveTargetBranch(this);
		}
		return getTargetBranch();
	}

	public BranchProtection getBranchProtection() {
		return getBranchProtection(getEffectiveTargetBranch());
	}

	private BranchProtection getBranchProtection(String targetBranch) {
		return getTargetProject().getBranchProtection(targetBranch, getSubmitter());
	}

	public List<String> getChangedFiles() {
		return getTargetProject().getChangedFiles(getComparisonBase().commit(), getLatestUpdate().getHeadCommitId());
	}

	public void invalidateGitState() {
		prefetchedLatestUpdate = null;
		sortedUpdates = null;
		mergedIntoTarget = null;
		sourceOutdated = null;
		commits = null;
		commitsByUpdate = null;
		fixedIssueIds = null;
		buildRequirement = null;
		sourceCommitMessageErrorOpt = null;
		violatedFileTypes = null;
	}

	public BuildRequirement getBuildRequirement() {
		if (buildRequirement == null)
			buildRequirement = getBranchProtection().getBuildRequirement(this::getChangedFiles);
		return buildRequirement;
	}
	
	/** The selected PR's merge message can still be edited in the manual merge dialog. */
	@Nullable
	public String checkMergeCondition() {
		var blocker = getBlockingAncestor();
		if (blocker != null)
			return blocker.getStackBlockingMessage();
		var error = checkStatus();
		return error != null ? error : checkOwnMergeCondition(getCurrentMergePreview());
	}

	@Nullable
	public PullRequest getBlockingAncestor() {
		if (isOpen() && !isNew() && getTargetProject().equals(getSourceProject())) {
			var trunks = getTargetProject().getPullRequestTrunkBranches();
			if (!trunks.isEmpty() && !trunks.contains(getTargetBranch()))
				return getPullRequestService().getBlockingAncestor(this);
		}
		return null;
	}

	public String getStackBlockingMessage() {
		return "Blocked by pull request #%d (%s ← %s)".formatted(getNumber(), getTargetBranch(), getSourceBranch());
	}

	@Nullable
	private String checkStatus() {
    	if (!isOpen())
    		return _T("Pull request already closed");
		String reconciliationError = getReconciliationError();
		if (reconciliationError != null)
			return MessageFormat.format(_T("Pull request is in error: {0}"), reconciliationError);
		if (isWorkInProgress())
			return _T("Pull request is work in progress");
		return null;
	}

	@Nullable
	public String checkOwnMergeCondition(@Nullable MergePreview preview) {
		var error = checkStatus();
		if (error != null)
			return error;
    	if (preview == null)
    		return _T("Merge preview not calculated yet");
		if (preview.getMergeCommitHash() == null)
			return preview.getFailure() != null ? preview.getFailure().describe() : _T("There are merge conflicts");
    	if (!isAllReviewsApproved())
    		return _T("Waiting for approvals");
		if (!isBuildRequirementSatisfied(preview))
    		return _T("Some required builds not passed");
    	if (!isSignatureRequirementSatisfied())
    		return _T("No valid signature for head commit");
		var commitMessageError = checkSourceCommitMessages();
		if (commitMessageError != null)
			return commitMessageError.toString();		
		var violatedFileTypes = getViolatedFileTypes();
		if (!violatedFileTypes.isEmpty())
			return MessageFormat.format(_T("Disallowed file type(s): {0}"), StringUtils.join(violatedFileTypes, ", "));
		return null;
	}
	
	public String getDefaultMergeCommitMessage() {
		return getDefaultMergeCommitMessage(getEffectiveTargetBranch());
	}

	public String getDefaultMergeCommitMessage(String targetBranch) {
		if (getMergeStrategy() != SQUASH_SOURCE_BRANCH_COMMITS) {
			return "Merges PR #" + getNumber() + " from " + getSourceBranch()
					+ " into " + targetBranch + "\n\n" + getTitle();
		} else {
			var commitMessage = getTitle();
			if (getDescription() != null)
				commitMessage += "\n\n" + getDescription();
			commitMessage += "\n\n" + "Merges PR #" + getNumber() + " from " + getSourceBranch()
					+ " into " + targetBranch;
			return commitMessage;
		}
	}

	@Nullable
	public String checkMergeCommitMessage(@Nullable String commitMessage) {
		if (!isMergeCommitMessageRequired())
			return null;
		return checkMergeCommitMessage(getEffectiveTargetBranch(), commitMessage);
	}

	@Nullable
	public String checkMergeCommitMessage(String targetBranch, @Nullable String commitMessage) {
		if (commitMessage == null)
			commitMessage = getDefaultMergeCommitMessage(targetBranch);
		return getBranchProtection(targetBranch)
				.checkCommitMessage(commitMessage, getMergeStrategy() != SQUASH_SOURCE_BRANCH_COMMITS);
	}

	@Nullable
	public String checkReopenCondition() {
		if (isOpen())
			return _T("Pull request already opened");
		if (getTarget().getObjectName(false) == null)
			return _T("Target branch no longer exists");
		if (getSourceProject() == null)
			return _T("Source project no longer exists");
		if (getSource().getObjectName(false) == null)
			return _T("Source branch no longer exists");
		PullRequest request = getPullRequestService().findEffective(getTarget(), getSource());
		if (request != null) {
			if (request.isOpen())
				return _T("Another pull request already open for this change");
			else
				return _T("Change already merged");
		}
		
		if (getGitService().isMergedInto(getTargetProject(), null, 
				getSource().getObjectId(), getTarget().getObjectId())) {
			return _T("Source branch already merged into target branch");
		}
		
		return null;
	}
	
	@Nullable
	public String checkDeleteSourceBranchCondition() {
		if (!isMerged())
			return _T("Pull request not merged");
		if (getSourceProject() == null)
			return _T("Source project no longer exists");
		if (getSource().getObjectName(false) == null)
			return _T("Source branch no longer exists");
		if (getSource().isDefault())
			return _T("Source branch is default branch");
		if (getSourceProject().isPullRequestTrunkBranch(getSourceBranch()))
			return _T("Source branch is a trunk branch");
		MergePreview preview = getCurrentMergePreview();
		if (preview == null)
			return _T("Merge preview not calculated yet");
		if (!getSource().getObjectName().equals(preview.getHeadCommitHash()) 
				&& !getSource().getObjectName().equals(preview.getMergeCommitHash())) {
			return _T("Change not updated yet");
		}
		var source = getSource();
		var openRequests = getPullRequestService().queryOpen(source);
		if (openRequests.stream().anyMatch(request -> source.equals(request.getTarget())))
			return _T("Some other pull requests are opening to this branch");
		if (!openRequests.isEmpty())
			return _T("Some other open pull requests use this source branch");
		return null;
	}
	
	@Nullable
	public String checkRestoreSourceBranchCondition() {
		if (getSourceProject() == null)
			return _T("Source project no longer exists");
		if (getSource().getObjectName(false) != null)
			return _T("Source branch already exists");
		return null;
	}

	public boolean isMergeCommitMessageRequired() {
		if (mergeStrategy == SQUASH_SOURCE_BRANCH_COMMITS || mergeStrategy == CREATE_MERGE_COMMIT)
			return true;
		if (mergeStrategy == CREATE_MERGE_COMMIT_IF_NECESSARY) {
			var preview = getCurrentMergePreview();
			return preview != null && preview.getMergeCommitHash() != null
					&& !preview.getMergeCommitHash().equals(preview.getHeadCommitHash());
		}
		return false;
	}

	@Nullable
	public CommitMessageError checkCommitMessages() {
		var error = checkSourceCommitMessages();
		if (error == null && autoMerge.isEnabled()) {
			var messageError = checkMergeCommitMessage(autoMerge.getCommitMessage());
			if (messageError != null)
				return new CommitMessageError(null, messageError);
		}
		return error;
	}

	@Nullable
	public String checkAutoMergeCondition() {
		var error = checkMergeCondition();
		return error != null ? error : checkMergeCommitMessage(autoMerge.getCommitMessage());
	}

	@Nullable
	private CommitMessageError checkSourceCommitMessages() {
		if (mergeStrategy == SQUASH_SOURCE_BRANCH_COMMITS)
			return null;
		if (sourceCommitMessageErrorOpt == null) {
			var protection = getBranchProtection();
			sourceCommitMessageErrorOpt = protection.hasCommitMessageRules()
					? Optional.ofNullable(getGitService().checkCommitMessages(protection, getProject(),
							getComparisonBase().commit(), getLatestUpdate().getHeadCommitId(), new HashMap<>()))
					: Optional.empty();
		}
		return sourceCommitMessageErrorOpt.orElse(null);
	}

	public Collection<String> getViolatedFileTypes() {
		if (violatedFileTypes == null)
			violatedFileTypes = getBranchProtection().getViolatedFileTypes(this::getChangedFiles);
		return violatedFileTypes;
	}

	public static String getSerialLockName(Long requestId) {
		return "pull-request-" + requestId + "-serial";
	}
	
	public String getSummary(@Nullable Project currentProject) {
		return Emojis.getInstance().apply(getTitle()) + " (" + getReference().toString(currentProject)+ ")";
	}
	
	public int getThumbsUpCount() {
		return thumbsUpCount;
	}

	public void setThumbsUpCount(int thumbsUpCount) {
		this.thumbsUpCount = thumbsUpCount;
	}

	public int getThumbsDownCount() {
		return thumbsDownCount;
	}

	public void setThumbsDownCount(int thumbsDownCount) {
		this.thumbsDownCount = thumbsDownCount;
	}

	public int getSmileCount() {
		return smileCount;
	}

	public void setSmileCount(int smileCount) {
		this.smileCount = smileCount;
	}

	public int getTadaCount() {
		return tadaCount;
	}

	public void setTadaCount(int tadaCount) {
		this.tadaCount = tadaCount;
	}

	public int getConfusedCount() {
		return confusedCount;
	}

	public void setConfusedCount(int confusedCount) {
		this.confusedCount = confusedCount;
	}

	public int getHeartCount() {
		return heartCount;
	}

	public void setHeartCount(int heartCount) {
		this.heartCount = heartCount;
	}

	public int getEyesCount() {
		return eyesCount;
	}

	public void setEyesCount(int eyesCount) {
		this.eyesCount = eyesCount;
	}

	public int getTickCount() {
		return tickCount;
	}

	public void setTickCount(int tickCount) {
		this.tickCount = tickCount;
	}
	
	public boolean isWorkInProgress() {
		return workInProgress;
	}

	public void setWorkInProgress(boolean workInProgress) {
		this.workInProgress = workInProgress;
	}

	// Remove issue number suffix if there is any
	public String cleanTitle(String title) {
        var cleanedTitle = title.replaceFirst("\\s*\\([a-zA-Z]+-\\d+\\)$", "");
        cleanedTitle = cleanedTitle.replaceFirst("\\s*\\(#\\d+\\)$", "").trim();
        if (cleanedTitle.length() != 0)
            return cleanedTitle;
		else
			return title;
	}

	public BranchSemantic getSourceBranchSemantic() {
		var work = getSourceBranch();
		boolean workInProgress = false;
		if (work.toLowerCase().startsWith("wip-") 
				|| work.toLowerCase().startsWith("wip_") 
				|| work.toLowerCase().startsWith("wip/")) {
			workInProgress = true;
			work = work.substring(4);
		}
		var commitTypes = CONVENTIONAL_COMMIT_TYPES;
		var branchProtection = getBranchProtection();
		if (branchProtection.getCommitMessageChecker() instanceof ConventionalCommitChecker conventionalCommitChecker 
				&& !conventionalCommitChecker.getCommitTypes().isEmpty()) {
			commitTypes = conventionalCommitChecker.getCommitTypes();
		}
		String workType = null;
		for (var commitType: commitTypes) {
			if (work.toLowerCase().startsWith(commitType + "-") 
					|| work.toLowerCase().startsWith(commitType + "_") 
					|| work.toLowerCase().startsWith(commitType + "/")) {
				workType = commitType;
				work = work.substring(commitType.length() + 1);
				break;
			}
		}
		return new BranchSemantic(workInProgress, workType, StringUtils.trimToNull(work));
	}

	public String getTitlePrefix(BranchSemantic sourceBranchSemantic) {
		var prefixBuilder = new StringBuilder();
		if (sourceBranchSemantic.getWorkType() != null) {
			prefixBuilder.append(sourceBranchSemantic.getWorkType()).append(": ");
		}
		return prefixBuilder.toString();
	}

	public String generateTitleFromBranch() {
		var sourceBranchSemantic = getSourceBranchSemantic();
		var title = getTitlePrefix(sourceBranchSemantic);
		if (sourceBranchSemantic.getWorkDescription() != null) {
			title += StringUtils.capitalize(sourceBranchSemantic.getWorkDescription().toLowerCase().replace('-', ' ').replace('_', ' ').replace('/', ' '));
		}
		return title.trim();
	}

	public String generateTitleFromSingleCommit(RevCommit commit) {
		return cleanTitle(commit.getShortMessage());
	}
	
	@Nullable
	public String generateDescriptionFromSingleCommit(RevCommit commit) {
		var shortMessage = commit.getShortMessage();
		var description = commit.getFullMessage().substring(shortMessage.length()).trim();
		if (description.length() == 0)
			description = null;
		return description;
	}

	@Nullable
	public User getResponsibilityAi(Predicate<User> hasResponsibility) {
		return getAssignees().stream()
				.filter(it -> it.getType() == AI && hasResponsibility.test(it))
				.min(Comparator.comparing(User::getId))
				.orElse(getSubmitter().getType() == AI ? getSubmitter() : null);
	}

	@Nullable
	public User getMergeAssigneeAi() {
		return getMergeAssigneeAi(getAssignees());
	}

	@Nullable
	public static User getMergeAssigneeAi(Collection<User> assignees) {
		return assignees.stream()
				.filter(it -> it.getType() == AI && it.getAiSetting().shouldMergeIfAcceptable())
				.min(Comparator.comparing(User::getId))
				.orElse(null);
	}

	private static PullRequestService getPullRequestService() {
		return OneDev.getInstance(PullRequestService.class);
	}

}
