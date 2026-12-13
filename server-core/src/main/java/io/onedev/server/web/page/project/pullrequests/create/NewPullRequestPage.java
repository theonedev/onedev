package io.onedev.server.web.page.project.pullrequests.create;

import static io.onedev.server.ai.ToolUtils.getDiffTools;
import static io.onedev.server.ai.ToolUtils.wrapForChat;
import static io.onedev.server.model.PullRequest.MAX_DESCRIPTION_LEN;
import static io.onedev.server.search.commit.Revision.Type.COMMIT;
import static io.onedev.server.web.translation.Translation._T;
import static org.unbescape.html.HtmlEscape.escapeHtml5;
import static org.apache.wicket.ajax.attributes.CallbackParameter.explicit;
import static org.unbescape.javascript.JavaScriptEscape.escapeJavaScript;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashMap;


import jakarta.inject.Inject;

import org.apache.wicket.Component;
import org.apache.wicket.RestartResponseAtInterceptPageException;
import org.apache.wicket.Session;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.attributes.AjaxRequestAttributes;
import org.apache.wicket.ajax.form.OnChangeAjaxBehavior;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.behavior.AttributeAppender;
import io.onedev.server.web.component.AjaxLazyLoadPanel;
import org.apache.wicket.feedback.FencedFeedbackPanel;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.head.JavaScriptHeaderItem;
import org.apache.wicket.markup.head.OnLoadHeaderItem;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.Button;
import org.apache.wicket.markup.html.form.CheckBox;
import org.apache.wicket.markup.html.form.DropDownChoice;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.html.form.IChoiceRenderer;
import org.apache.wicket.markup.html.form.TextField;
import org.apache.wicket.markup.html.link.BookmarkablePageLink;
import org.apache.wicket.markup.html.link.Link;
import org.apache.wicket.markup.html.panel.Fragment;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.LoadableDetachableModel;
import org.apache.wicket.model.Model;
import org.apache.wicket.request.cycle.RequestCycle;
import org.apache.wicket.request.mapper.parameter.PageParameters;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.revwalk.RevCommit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.base.Preconditions;
import com.google.common.collect.Lists;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.ai.ChatTool;
import io.onedev.server.attachment.AttachmentSupport;
import io.onedev.server.attachment.ProjectAttachmentSupport;
import io.onedev.server.codequality.CodeProblem;
import io.onedev.server.codequality.CoverageStats;
import io.onedev.server.codequality.CoverageStatus;
import io.onedev.server.codequality.ProblemReport;
import io.onedev.server.exception.ExceptionUtils;
import io.onedev.server.exception.RedundantPullRequestException;
import io.onedev.server.exception.RedundantPullRequestException.Reason;
import io.onedev.server.exception.UnrelatedPullRequestHistoryException;
import io.onedev.server.git.GitUtils;
import io.onedev.server.git.service.RefFacade;
import io.onedev.server.model.Build;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestAssignment;
import io.onedev.server.model.PullRequestLabel;
import io.onedev.server.model.PullRequestReview;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.User;
import io.onedev.server.model.support.pullrequest.MergePreview;
import io.onedev.server.model.support.pullrequest.MergeStrategy;
import io.onedev.server.persistence.dao.Dao;
import io.onedev.server.search.commit.CommitQuery;
import io.onedev.server.search.commit.Revision;
import io.onedev.server.search.commit.RevisionCriteria;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.CodeCommentStatusChangeService;
import io.onedev.server.service.LabelSpecService;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.service.SettingService;
import io.onedev.server.util.Pair;
import io.onedev.server.util.ProjectAndBranch;
import io.onedev.server.util.diff.WhitespaceOption;
import io.onedev.server.web.ajaxlistener.DisableGlobalAjaxIndicatorListener;
import io.onedev.server.web.behavior.AbstractPostAjaxBehavior;
import io.onedev.server.web.behavior.ReferenceInputBehavior;
import io.onedev.server.web.component.branch.BranchLink;
import io.onedev.server.web.component.branch.picker.AffinalBranchPicker;
import io.onedev.server.web.component.comment.CommentInput;
import io.onedev.server.web.component.commit.list.CommitListPanel;
import io.onedev.server.web.component.diff.revision.RevisionAnnotationSupport;
import io.onedev.server.web.component.diff.revision.RevisionDiffPanel;
import io.onedev.server.web.component.link.ViewStateAwarePageLink;
import io.onedev.server.web.component.pullrequest.assignment.AssignmentListPanel;
import io.onedev.server.web.component.pullrequest.review.ReviewListPanel;
import io.onedev.server.web.component.svg.SpriteImage;
import io.onedev.server.web.component.tabbable.AjaxActionTab;
import io.onedev.server.web.component.tabbable.Tab;
import io.onedev.server.web.component.tabbable.Tabbable;
import io.onedev.server.web.editable.BeanContext;
import io.onedev.server.web.page.project.ProjectPage;
import io.onedev.server.web.page.project.commits.CommitDetailPage;
import io.onedev.server.web.page.project.compare.RevisionComparePage;
import io.onedev.server.web.page.project.overview.ProjectOverviewPage;
import io.onedev.server.web.page.project.pullrequests.ProjectPullRequestsPage;
import io.onedev.server.web.page.project.pullrequests.detail.PullRequestDetailPage;
import io.onedev.server.web.page.project.pullrequests.detail.activities.PullRequestActivitiesPage;
import io.onedev.server.web.page.security.LoginPage;
import io.onedev.server.web.util.DiffPlanarRange;
import io.onedev.server.web.util.TextUtils;
import io.onedev.server.web.util.editbean.LabelsBean;

public class NewPullRequestPage extends ProjectPage implements RevisionAnnotationSupport {

	private static final Logger logger = LoggerFactory.getLogger(NewPullRequestPage.class);
	
	private static final String TABS_ID = "tabs";
	
	private static final String TAB_PANEL_ID = "tabPanel";

	private static final String PARAM_BLAME = "blame";
	
	@Inject
	private SettingService settingService;

	@Inject
	private ObjectMapper objectMapper;

	@Inject
	private CodeCommentService codeCommentService;

	@Inject
	private PullRequestService pullRequestService;

	@Inject
	private Dao dao;

	@Inject
	private LabelSpecService labelSpecService;

	@Inject
	private CodeCommentReplyService codeCommentReplyService;

	@Inject
	private CodeCommentStatusChangeService codeCommentStatusChangeService;

	private ProjectAndBranch target;
	
	private ProjectAndBranch source;
	
	private final IModel<PullRequest> requestModel;

	private Reason redundancyReason;

	private String draftTargetHead;
	
	private final IModel<Collection<CodeComment>> commentsModel = 
			new LoadableDetachableModel<Collection<CodeComment>>() {

		@Override
		protected Collection<CodeComment> load() {
			return codeCommentService.query(projectModel.getObject(), 
					getPullRequest().getComparisonBase().commit(), getPullRequest().getLatestUpdate().getHeadCommitId());
		}
		
	};
	
	private Long commentId;
	
	private DiffPlanarRange mark;

	private String blobPath;

	private boolean blame;
	
	private String pathFilter;
	
	private WhitespaceOption whitespaceOption;
	
	private Component assignToMeLink;
	
	private Component assigneesContainer;
	
	public static PageParameters paramsOf(Project project, ProjectAndBranch target, ProjectAndBranch source) {
		PageParameters params = paramsOf(project);
		if (target.getBranch() != null)
			params.set("target", target.toString());
		else
			params.set("target", target.getProjectId());
		if (source.getBranch() != null)
			params.set("source", source.toString());
		else
			params.set("source", source.getProjectId());
		return params;
	}

	private PageParameters paramsForComparison(ProjectAndBranch target, ProjectAndBranch source) {
		PageParameters params = paramsOf(getProject(), target, source);
		if (blame)
			params.set(PARAM_BLAME, true);
		return params;
	}

	@Nullable
	private String suggestSourceBranch() {
		User user = getLoginUser();
		Collection<String> verifiedEmailAddresses = user.getVerifiedEmailAddresses();
		List<Pair<String, Integer>> branchUpdates = new ArrayList<>(); 
		for (RefFacade ref: getProject().getBranchRefs()) {
			RevCommit commit = (RevCommit) ref.getPeeledObj();
			if (verifiedEmailAddresses.contains(commit.getAuthorIdent().getEmailAddress().toLowerCase()))
				branchUpdates.add(new Pair<>(GitUtils.ref2branch(ref.getName()), commit.getCommitTime()));
		}
		branchUpdates.sort(Comparator.comparing(Pair::getRight));
		if (!branchUpdates.isEmpty())
			return branchUpdates.get(branchUpdates.size()-1).getLeft();
		else
			return getProject().getDefaultBranch();
	}
	
	public NewPullRequestPage(PageParameters params) {
		super(params);
		
		User currentUser = getLoginUser();
		if (currentUser == null)
			throw new RestartResponseAtInterceptPageException(LoginPage.class);

		blame = params.get(PARAM_BLAME).toBoolean(false);
		String targetParam = params.get("target").toString();
		String sourceParam = params.get("source").toString();
		String suggestedSourceBranch = null;
		if (targetParam != null) {
			target = new ProjectAndBranch(targetParam);
		} else {
			suggestedSourceBranch = suggestSourceBranch();
			if (suggestedSourceBranch != null) {
				if (!suggestedSourceBranch.equals(getProject().getDefaultBranch())) {
					target = new ProjectAndBranch(getProject(), getProject().getDefaultBranch());
	 			} else if (getProject().getForkedFrom() != null && SecurityUtils.canReadCode(getProject().getForkedFrom())) {
					target = new ProjectAndBranch(getProject().getForkedFrom(), 
							getProject().getForkedFrom().getDefaultBranch());
				} else {
					target = new ProjectAndBranch(getProject(), getProject().getDefaultBranch());
				}
			} else {
				target = new ProjectAndBranch(getProject(), null);
			}
		}
		
		if (sourceParam != null) {
			source = new ProjectAndBranch(sourceParam);
		} else {
			if (suggestedSourceBranch == null) 
				suggestedSourceBranch = suggestSourceBranch();
			source = new ProjectAndBranch(getProject(), suggestedSourceBranch);
		}

		requestModel = new DraftModel();
		requestModel.setObject(getInitialRequest(currentUser));
	}

	@Nullable
	private PullRequest getInitialRequest(User submitter) {
		if (target.getBranch() == null || source.getBranch() == null)
			return null;

		var request = new PullRequest();
		request.setTarget(target);
		request.setSource(source);
		request.setSubmitter(submitter);
		request.setWorkInProgress(request.getSourceBranchSemantic().isWorkInProgress());
		try {
			pullRequestService.prepareDraft(request);
		} catch (RedundantPullRequestException e) {
			redundancyReason = e.getReason();
			if (redundancyReason instanceof Reason.ExistingRequest existing)
				return pullRequestService.load(existing.requestId());
			return null;
		} catch (UnrelatedPullRequestHistoryException e) {
			return null;
		}

		draftTargetHead = target.getObjectName();
		var commits = request.getLatestUpdate().getCommits();
		if (commits.size() == 1) {
			var commit = commits.get(0);
			request.setTitle(request.generateTitleFromSingleCommit(commit));
			request.setDescription(request.generateDescriptionFromSingleCommit(commit));
		} else if (settingService.getAiSetting().getLiteModelSetting() == null) {
			request.setTitle(request.generateTitleFromBranch());
		}
		return request;
	}

	// Only scalar draft selections survive a Wicket request. Resolve users and
	// projects in the session handling the next Ajax callback or form submission.
	private class DraftModel extends LoadableDetachableModel<PullRequest> {
		private Long requestId;
		private String head;
		private String uuid;
		private boolean prepared;
		private String reconciliationError;
		private String title;
		private String description;
		private boolean workInProgress;
		private MergeStrategy strategy;
		private MergePreview preview;
		private final Map<Long, PullRequestReview.Status> reviewers = new LinkedHashMap<>();
		private final List<Long> assignees = new ArrayList<>();

		@Override
		protected void onDetach() {
			var request = getObject();
			if (request != null) {
				requestId = request.getId();
				if (request.isNew()) {
					head = request.getLatestUpdate().getHeadCommitHash();
					uuid = request.getUUID();
					prepared = request.isDraftPrepared();
					reconciliationError = request.getReconciliationError();
					title = request.getTitle();
					description = request.getDescription();
					workInProgress = request.isWorkInProgress();
					strategy = request.getMergeStrategy();
					preview = request.getMergePreview();
					reviewers.clear();
					for (var review : request.getReviews())
						reviewers.put(review.getUser().getId(), review.getStatus());
					assignees.clear();
					for (var assignment : request.getAssignments())
						assignees.add(assignment.getUser().getId());
				}
			}
		}

		@Override
		protected PullRequest load() {
			if (requestId != null)
				return pullRequestService.load(requestId);
			if (head == null)
				return null;
			var request = new PullRequest();
			request.setSource(source);
			request.setTarget(target);
			request.setSubmitter(SecurityUtils.getAuthUser());
			request.setUUID(uuid);
			request.setTitle(title);
			request.setDescription(description);
			request.setWorkInProgress(workInProgress);
			request.setMergeStrategy(strategy);
			request.setMergePreview(preview);
			request.setDraftPrepared(prepared);
			request.setReconciliationError(reconciliationError);
			var update = new PullRequestUpdate();
			update.setRequest(request);
			update.setHeadCommitHash(head);
			update.recordTarget(target.getObjectId());
			request.getUpdates().add(update);
			reviewers.forEach((id, reviewStatus) -> {
				var review = new PullRequestReview();
				review.setUser(dao.load(User.class, id));
				review.setStatus(reviewStatus);
				review.setRequest(request);
				request.getReviews().add(review);
			});
			for (var id : assignees) {
				var assignment = new PullRequestAssignment();
				assignment.setUser(dao.load(User.class, id));
				assignment.setRequest(request);
				request.getAssignments().add(assignment);
			}
			return request;
		}
	}
	
	private PullRequest getPullRequest() {
		return requestModel.getObject();
	}
		
	@Override
	protected void onInitialize() {
		super.onInitialize();

		add(new AffinalBranchPicker("target", target.getProjectId(), target.getBranch()) {

			@Override
			protected void onSelect(AjaxRequestTarget target, Project project, String branch) {
				PageParameters params = paramsForComparison(new ProjectAndBranch(project, branch), source);
				
				/*
				 * Use below code instead of calling setResponsePage() to make sure the dropdown is 
				 * closed while creating the new page as otherwise clicking other places in original page 
				 * while new page is loading will result in ComponentNotFound issue for the dropdown 
				 * component
				 */
				String url = RequestCycle.get().urlFor(NewPullRequestPage.class, params).toString();
				target.appendJavaScript(String.format("window.location.href='%s';", url));
			}
			
		});
		
		if (target.getBranch() != null) {
			PageParameters params = CommitDetailPage.paramsOf(target.getProject(), target.getObjectName());
			Link<Void> targetCommitLink = new ViewStateAwarePageLink<Void>("targetCommitLink", CommitDetailPage.class, params);
			targetCommitLink.add(new Label("message", target.getCommit().getShortMessage()));
			add(targetCommitLink);
		} else {
			WebMarkupContainer targetCommitLink = new WebMarkupContainer("targetCommitLink");
			targetCommitLink.add(new WebMarkupContainer("message"));
			targetCommitLink.setVisible(false);
			add(targetCommitLink);
		}
		
		add(new AffinalBranchPicker("source", source.getProjectId(), source.getBranch()) {

			@Override
			protected void onSelect(AjaxRequestTarget target, Project project, String branch) {
				PageParameters params = paramsForComparison(NewPullRequestPage.this.target,
						new ProjectAndBranch(project, branch)); 
				
				// Refer to comments in target branch picker for not using setResponsePage 
				String url = RequestCycle.get().urlFor(NewPullRequestPage.class, params).toString();
				target.appendJavaScript(String.format("window.location.href='%s';", url));
			}
			
		});
		
		if (source.getBranch() != null) {
			PageParameters params = CommitDetailPage.paramsOf(source.getProject(), source.getObjectName());
			Link<Void> sourceCommitLink = new ViewStateAwarePageLink<Void>("sourceCommitLink", CommitDetailPage.class, params);
			sourceCommitLink.add(new Label("message", source.getCommit().getShortMessage()));
			add(sourceCommitLink);
		} else {
			WebMarkupContainer sourceCommitLink = new WebMarkupContainer("sourceCommitLink");
			sourceCommitLink.add(new WebMarkupContainer("message"));
			sourceCommitLink.setVisible(false);
			add(sourceCommitLink);
		}
		
		add(new Link<Void>("swap") {

			@Override
			public void onClick() {
				setResponsePage(NewPullRequestPage.class, paramsForComparison(source, target));
			}
			
		}.add(AttributeAppender.append("data-tippy-content", Model.of(_T("Swap")))));
		
		Fragment fragment;
		PullRequest request = getPullRequest();
		if (target.getBranch() == null || source.getBranch() == null) 
			fragment = newBranchNotSpecifiedFrag();
		else if (request != null && request.getId() != null && (request.isOpen() || !request.isMergedIntoTarget()))
			fragment = newEffectiveFrag();
		else if (redundancyReason instanceof Reason.SameBranch)
			fragment = newSameBranchFrag();
		else if (redundancyReason instanceof Reason.TargetUpToDate || (request != null && request.isMerged()))
			fragment = newAcceptedFrag();
		else if (request == null)
			fragment = newUnrelatedHistoryFrag();
		else
			fragment = newCanSendFrag();
		add(fragment);

		if (getPullRequest() != null) {
			List<Tab> tabs = new ArrayList<>();
			
			tabs.add(new AjaxActionTab(Model.of(_T("Commits"))) {
				
				@Override
				protected void onSelect(AjaxRequestTarget target, Component tabLink) {
					Component panel = newCommitsPanel();
					getPage().replace(panel);
					target.add(panel);
					resizeWindow(target);
				}
				
			});

			tabs.add(new AjaxActionTab(Model.of(_T("File Changes"))) {
				
				@Override
				protected void onSelect(AjaxRequestTarget target, Component tabLink) {
					Component panel = newRevisionDiffPanel();
					getPage().replace(panel);
					target.add(panel);
					resizeWindow(target);
				}
				
			});

			add(new Tabbable(TABS_ID, tabs) {

				@Override
				protected void onConfigure() {
					super.onConfigure();
					setVisible(!getPullRequest().isMerged());
				}
				
			});
			
			add(newCommitsPanel());
		} else {
			add(new WebMarkupContainer(TABS_ID).setVisible(false));
			add(new WebMarkupContainer(TAB_PANEL_ID).setVisible(false));
		}
		
		setOutputMarkupId(true);
	}
	
	private Component newCommitsPanel() {
		return new CommitListPanel(TAB_PANEL_ID, Model.of((String)null)) {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(!NewPullRequestPage.this.getPullRequest().isMerged());
			}

			@Override
			protected CommitQuery getBaseQuery() {
				PullRequest request = NewPullRequestPage.this.getPullRequest();
				List<Revision> revisions = new ArrayList<>();
				for (var tip : request.getTargetTips(request.getLatestUpdate(), request.getTarget().getObjectId()))
					revisions.add(new Revision(COMMIT, tip.name(), true));
				revisions.add(new Revision(COMMIT, request.getLatestUpdate().getHeadCommitHash(), false));
				return new CommitQuery(Lists.newArrayList(new RevisionCriteria(revisions)));
			}

			@Override
			protected Project getProject() {
				return NewPullRequestPage.this.getPullRequest().getTargetProject();
			}

		}.setOutputMarkupId(true);
	}
	
	private RevisionDiffPanel getRevisionDiff() {
		return (RevisionDiffPanel) get(TAB_PANEL_ID);
	}

	private RevisionDiffPanel newRevisionDiffPanel() {
		PullRequest request = getPullRequest();
		
		IModel<Boolean> blameModel = new IModel<>() {

			@Override
			public void detach() {
			}

			@Override
			public Boolean getObject() {
				return blame;
			}

			@Override
			public void setObject(Boolean blame) {
				NewPullRequestPage.this.blame = blame;
			}
			
		};
		IModel<String> pathFilterModel = new IModel<String>() {

			@Override
			public void detach() {
			}

			@Override
			public String getObject() {
				return pathFilter;
			}

			@Override
			public void setObject(String object) {
				pathFilter = object;
				commentId = null;
				blobPath = null;
				mark = null;
			}
			
		};
		IModel<WhitespaceOption> whitespaceOptionModel = new IModel<WhitespaceOption>() {

			@Override
			public void detach() {
			}

			@Override
			public WhitespaceOption getObject() {
				if (whitespaceOption != null) {
					return whitespaceOption;
				} else if (getOpenComment() != null) {
					return getOpenComment().getCompareContext().getWhitespaceOption();
				} else {
					return null;
				}
			}

			@Override
			public void setObject(WhitespaceOption object) {
				whitespaceOption = object;
			}
			
		};

		var comparisonBase = request.getComparisonBase();
		String comparisonBaseHash = comparisonBase.commit().name();
		RevisionDiffPanel diffPanel = new RevisionDiffPanel(TAB_PANEL_ID, comparisonBaseHash,
				request.getLatestUpdate().getHeadCommitHash(), blobPath, mark, pathFilterModel, whitespaceOptionModel, blameModel, this) {

			@Override
			protected void onChangeSelected(AjaxRequestTarget target, String blobPath) {
				NewPullRequestPage.this.blobPath = blobPath;
				commentId = null;
				mark = null;
			}

			@Override
			protected void onMark(AjaxRequestTarget target, String blobPath, DiffPlanarRange mark) {
				NewPullRequestPage.this.blobPath = blobPath;
				NewPullRequestPage.this.mark = mark;
			}

			@Override
			@Nullable
			protected String getMarkUrl(String blobPath, DiffPlanarRange mark) {
				if (mark.isLeftSide() && comparisonBase.synthetic())
					return null;
				RevisionComparePage.State state = new RevisionComparePage.State();
				state.blobPath = blobPath;
				state.mark = mark;
				state.blame = blame;
				state.leftSide = new ProjectAndBranch(target.getProject(), comparisonBaseHash);
				state.rightSide = new ProjectAndBranch(target.getProject(), NewPullRequestPage.this.getPullRequest().getLatestUpdate().getHeadCommitHash());
				state.pathFilter = pathFilter;
				state.tabPanel = RevisionComparePage.TabPanel.FILE_CHANGES;
				state.whitespaceOption = whitespaceOption;
				state.compareWithMergeBase = false;
				return urlFor(RevisionComparePage.class, RevisionComparePage.paramsOf(target.getProject(), state)).toString();
			}

			@Override
			protected Project getProject() {
				return target.getProject();
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(!NewPullRequestPage.this.getPullRequest().isMerged());
			}

		};
		diffPanel.setOutputMarkupId(true);
		return diffPanel;
	}

	private Fragment newEffectiveFrag() {
		Fragment fragment = new Fragment("status", "effectiveFrag", this);

		fragment.add(new Label("description", new IModel<String>() {

			@Override
			public String getObject() {
				if (requestModel.getObject().isOpen())
					return "This change is already opened for merge by ";
				else 
					return "This change is squashed/rebased onto base branch via ";
			}
			
		}).setEscapeModelStrings(false));
		
		fragment.add(new Link<Void>("link") {

			@Override
			protected void onInitialize() {
				super.onInitialize();
				add(new Label("label", new IModel<String>() {

					@Override
					public String getObject() {
						return MessageFormat.format(_T("pull request {0}"), getPullRequest().getReference().toString(getProject()));
					}
					
				}));
			}

			@Override
			public void onClick() {
				PageParameters params = PullRequestDetailPage.paramsOf(getPullRequest());
				setResponsePage(PullRequestActivitiesPage.class, params);
			}
			
		});
		
		return fragment;
	}
	
	private Fragment newSameBranchFrag() {
		return new Fragment("status", "sameBranchFrag", this);
	}
	
	private Fragment newUnrelatedHistoryFrag() {
		return new Fragment("status", "unrelatedHistoryFrag", this);
	}
	
	private Fragment newBranchNotSpecifiedFrag() {
		return new Fragment("status", "branchNotSpecifiedFrag", this);
	}
	
	private Fragment newAcceptedFrag() {
		Fragment fragment = new Fragment("status", "mergedFrag", this);
		fragment.add(new BranchLink("sourceBranch", source));
		fragment.add(new BranchLink("targetBranch", target));
		fragment.add(new Link<Void>("swapBranches") {

			@Override
			public void onClick() {
				setResponsePage(
						NewPullRequestPage.class, 
						paramsForComparison(source, target));
			}
			
		});
		return fragment;
	}
	
	@Override
	protected String getRobotsMeta() {
		return "noindex,nofollow";
	}
	
	private Fragment newCanSendFrag() {
		var behavior = new AbstractPostAjaxBehavior() {

			@Override
			protected void respond(AjaxRequestTarget target) {
				var params = RequestCycle.get().getRequest().getPostParameters();
				var suggestTitle = params.getParameterValue("suggestTitle").toBoolean();
				var suggestDescription = params.getParameterValue("suggestDescription").toBoolean();

				var chatModel = Preconditions.checkNotNull(settingService.getAiSetting().getLiteModel());

				String title;
				String description;
				try {
					var titleAndDescription = pullRequestService.suggestTitleAndDescription(
							getPullRequest(), chatModel, suggestTitle, suggestDescription);
					title = titleAndDescription.getLeft();
					description = titleAndDescription.getRight();
					if (title == null)
						title = "";
					if (description == null)
						description = "";
				} catch (Exception e) {
					title = "";
					description = "";
					var explicitException = ExceptionUtils.find(e, ExplicitException.class);
					if (explicitException != null) {
						Session.get().error(explicitException.getMessage());
					} else {
						logger.error("Error suggesting title/description", e);
						Session.get().error("Error suggesting title/description, check server log for details");
					}
				}
				var script = String.format("onedev.server.newPullRequest.titleAndDescriptionSuggested('%s', '%s');", 
						escapeJavaScript(title), escapeJavaScript(description));
				target.appendJavaScript(script);
			}

		};
		Fragment fragment = new Fragment("status", "canSendFrag", this) {

			@Override
			public void renderHead(IHeaderResponse response) {
				super.renderHead(response);
				
				CharSequence callback;
				if (getPullRequest().getLatestUpdate().getCommits().size() != 1
						&& settingService.getAiSetting().getLiteModelSetting() != null) {
					callback = behavior.getCallbackFunction(explicit("suggestTitle"), explicit("suggestDescription"));
				} else {
					callback = "undefined";
				}
				var translations = new HashMap<String, String>();
				translations.put("suggesting-title", _T("Suggesting title..."));
				translations.put("suggesting-description", _T("Suggesting description..."));
				try {
					var script = String.format("onedev.server.newPullRequest.onCanSendLoad(%s, %s);", 
							callback, objectMapper.writeValueAsString(translations));
					response.render(OnLoadHeaderItem.forScript(script));
				} catch (JsonProcessingException e) {
					throw new RuntimeException(e);
				}
			}

		};
		fragment.add(behavior);

		Form<?> form = new Form<Void>("form");
		fragment.add(form);
		
		var labelsBean = new LabelsBean();
		form.add(new Button("send") {

			@Override
			public void onSubmit() {
				super.onSubmit();
				
				var request = getPullRequest();
				if (!target.getObjectName().equals(draftTargetHead)
						|| !source.getObjectName().equals(request.getLatestUpdate().getHeadCommitHash())) {
					getSession().warn(_T("Either target branch or source branch has new commits just now, please re-check."));
					setResponsePage(NewPullRequestPage.class, paramsForComparison(target, source));
				} else {
					for (var label: labelsBean.getLabels()) {
						PullRequestLabel requestLabel = new PullRequestLabel();
						requestLabel.setSpec(labelSpecService.find(label));
						requestLabel.setRequest(request);
						request.getLabels().add(requestLabel);
					}

                    pullRequestService.open(request);
					
					setResponsePage(PullRequestActivitiesPage.class, PullRequestActivitiesPage.paramsOf(request));
				}			
				
			}
		});
		
		TextField<String> titleInput = new TextField<String>("title", new IModel<String>() {

			@Override
			public void detach() {
			}

			@Override
			public String getObject() {
				return getPullRequest().getTitle();
			}

			@Override
			public void setObject(String object) {
				getPullRequest().setTitle(object);
			}
			
		});
		titleInput.add(AttributeAppender.append("placeholder", Model.of(_T("Input title here"))));
		titleInput.add(new ReferenceInputBehavior() {
			
			@Override
			protected Project getProject() {
				return NewPullRequestPage.this.getProject();
			}
			
		});
		titleInput.setRequired(true).setLabel(Model.of(_T("Title")));
		
		form.add(new FencedFeedbackPanel("titleFeedback", titleInput));
		
		titleInput.add(AttributeAppender.append("class", new IModel<String>() {

			@Override
			public String getObject() {
				return !titleInput.isValid()?" is-invalid":"";
			}
			
		}));
		
		form.add(titleInput);
		form.add(new CheckBox("workInProgress", new IModel<Boolean>() {

			@Override
			public Boolean getObject() {
				return getPullRequest().isWorkInProgress();
			}

			@Override
			public void setObject(Boolean object) {
				getPullRequest().setWorkInProgress(object);
			}

		}));

		CommentInput descriptionInput = new CommentInput("description", new IModel<String>() {

			@Override
			public void detach() {
			}

			@Override
			public String getObject() {
				return NewPullRequestPage.this.getPullRequest().getDescription();
			}

			@Override
			public void setObject(String object) {
				NewPullRequestPage.this.getPullRequest().setDescription(object);
			}
			
		}, false) {

			@Override
			protected AttachmentSupport getAttachmentSupport() {
				return new ProjectAttachmentSupport(target.getProject(), 
						NewPullRequestPage.this.getPullRequest().getUUID(), 
						SecurityUtils.canManagePullRequests(target.getProject()));
			}

			@Override
			protected Project getProject() {
				return target.getProject();
			}

			@Override
			protected String getAutosaveKey() {
				return "project:" + getProject().getId() + ":new-pull-request";
			}
			
		};
		descriptionInput.add(validatable -> {
			if (validatable.getValue().length() > MAX_DESCRIPTION_LEN) {
				validatable.error(messageSource -> _T("Description too long"));
			}
		});
		
		descriptionInput.add(AttributeAppender.append("class", new IModel<String>() {

			@Override
			public String getObject() {
				return !descriptionInput.isValid()?" is-invalid":"";
			}
			
		}));
		
		form.add(descriptionInput);
		form.add(new FencedFeedbackPanel("descriptionFeedback", descriptionInput));

		form.add(newMergeStrategyContainer());
		form.add(new ReviewListPanel("reviewers") {

			@Override
			protected PullRequest getPullRequest() {
				return NewPullRequestPage.this.getPullRequest();
			}
			
		});
		form.add(assigneesContainer = new AssignmentListPanel("assignees") {

			@Override
			protected PullRequest getPullRequest() {
				return NewPullRequestPage.this.getPullRequest();
			}

			@Override
			protected void onAssignmentsChanged(AjaxRequestTarget target) {
				super.onAssignmentsChanged(target);
				target.add(assignToMeLink);
			}
		});
		form.add(assignToMeLink = new AjaxLink<Void>("assignToMe") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				var assignment = new PullRequestAssignment();
				assignment.setUser(SecurityUtils.getUser());
				assignment.setRequest(getPullRequest());
				getPullRequest().getAssignments().add(assignment);
				target.add(this);
				target.add(assigneesContainer);
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(!getPullRequest().getAssignees().contains(SecurityUtils.getUser())
						&& SecurityUtils.canWriteCode(getProject()));
			}
			
		}.setOutputMarkupPlaceholderTag(true));

		form.add(BeanContext.edit("labels", labelsBean));
		
		return fragment;
	}
	
	private Component newMergeStrategyContainer() {
		WebMarkupContainer container = new WebMarkupContainer("mergeStrategy");
		
		IModel<MergeStrategy> mergeStrategyModel = new IModel<MergeStrategy>() {

			@Override
			public void detach() {
			}

			@Override
			public MergeStrategy getObject() {
				return getPullRequest().getMergeStrategy();
			}

			@Override
			public void setObject(MergeStrategy object) {
				getPullRequest().setMergeStrategy(object);
			}
			
		};
		
		var mergeStrategies = Arrays.asList(MergeStrategy.values());
		var renderer = new IChoiceRenderer<MergeStrategy>() {

			@Override
			public Object getDisplayValue(MergeStrategy object) {
				return _T(TextUtils.getDisplayValue(object));
			}

			@Override
			public String getIdValue(MergeStrategy object, int index) {
				return object.name();
			}

			@Override
			public MergeStrategy getObject(String id, IModel<? extends List<? extends MergeStrategy>> choices) {
				return MergeStrategy.fromString(id);
			}
			
		};
		DropDownChoice<MergeStrategy> mergeStrategyDropdown = 
				new DropDownChoice<MergeStrategy>("select", mergeStrategyModel, mergeStrategies, renderer);

		mergeStrategyDropdown.add(new OnChangeAjaxBehavior() {
			
			@Override
			protected void onUpdate(AjaxRequestTarget target) {
				Component newContainer = newMergeStrategyContainer();
				container.replaceWith(newContainer);
				target.add(newContainer);
			}
			
		});
		
		container.add(mergeStrategyDropdown);
		
		container.add(new Label("help", _T(getPullRequest().getMergeStrategy().getDescription())));
		
		container.add(new AjaxLazyLoadPanel("status") {
			
			@Override
			protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
				super.updateAjaxAttributes(attributes);
				attributes.getAjaxCallListeners().add(new DisableGlobalAjaxIndicatorListener());
			}

			@Override
			public Component getLazyLoadComponent(String componentId) {
				PullRequest request = getPullRequest();
				var pendingParent = pullRequestService.updateDraftMergePreview(request);
				if (pendingParent != null) {
					return new Label(componentId, MessageFormat.format(
							_T("Waiting for a successful merge preview of pull request #{0}."), pendingParent.toString()));
				}
				var mergePreview = request.getMergePreview();

				if (mergePreview.getMergeCommitHash() != null) {
					String html = String.format("<svg class='icon mt-n1 mr-1'><use xlink:href='%s'/></svg> ", SpriteImage.getVersionedHref("tick-circle-o")) 
							+ _T("Able to merge without conflicts");
					Component result = new Label(componentId, html);
					result.add(AttributeAppender.append("class", "no-conflict"));
					result.setEscapeModelStrings(false);
					return result;
				} else { 
					String html = String.format("<svg class='icon mt-n1 mr-1'><use xlink:href='%s'/></svg> ", SpriteImage.getVersionedHref("warning-o")) 
							+ escapeHtml5(mergePreview.getFailure().describe())
							+ " " + _T("You can still create the pull request.");
					Component result = new Label(componentId, html);
					result.add(AttributeAppender.append("class", "conflict"));
					result.setEscapeModelStrings(false);
					return result;
				}
			}

			@Override
			public Component getLoadingComponent(String markupId) {
				String html = String.format("<svg class='icon spin mt-n1 mr-1'><use xlink:href='%s'/></svg> ", SpriteImage.getVersionedHref("loading")) 
						+ _T("Calculating merge preview...");
				Component component = new Label(markupId, html);
				component.add(AttributeAppender.append("class", "calculating"));
				component.setEscapeModelStrings(false);
				return component;
			}
			
		});
		
		container.setOutputMarkupId(true);		
		
		return container;
	}

	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(JavaScriptHeaderItem.forReference(new NewPullRequestResourceReference()));
	}

	@Override
	protected void onDetach() {
		requestModel.detach();
		commentsModel.detach();
		
		super.onDetach();
	}

	@Override
	public CodeComment getOpenComment() {
		if (commentId != null)
			return codeCommentService.load(commentId);
		else
			return null;
	}

	@Override
	public Map<CodeComment, PlanarRange> getOldComments(String blobPath) {
		Map<CodeComment, PlanarRange> oldComments = new HashMap<>();
		for (CodeComment comment: commentsModel.getObject()) {
			if (comment.getMark().getCommitId().equals(getPullRequest().getComparisonBase().commit())
					&& comment.getMark().getPath().equals(blobPath)) {
				oldComments.put(comment, comment.getMark().getRange());
			}
		}
		return oldComments;
	}

	@Override
	public Map<CodeComment, PlanarRange> getNewComments(String blobPath) {
		Map<CodeComment, PlanarRange> newComments = new HashMap<>();
		for (CodeComment comment: commentsModel.getObject()) {
			if (comment.getMark().getCommitId().equals(getPullRequest().getLatestUpdate().getHeadCommitId())
					&& comment.getMark().getPath().equals(blobPath)) {
				newComments.put(comment, comment.getMark().getRange());
			}
		}
		return newComments;
	}
	
	@Override
	public Collection<CodeProblem> getOldProblems(String blobPath) {
		Set<CodeProblem> problems = new HashSet<>();
		ObjectId mergeBase = getPullRequest().getComparisonBase().commit();
		for (Build build: target.getProject().getBuilds(mergeBase)) {
			problems.addAll(ProblemReport.getCodeProblems(build, blobPath, null));
		}
		return problems;
	}

	@Override
	public Collection<CodeProblem> getNewProblems(String blobPath) {
		Set<CodeProblem> problems = new HashSet<>();
		for (Build build: source.getProject().getBuilds(getPullRequest().getLatestUpdate().getHeadCommitId())) {
			problems.addAll(ProblemReport.getCodeProblems(build, blobPath, null));
		}
		return problems;
	}

	@Override
	public Map<Integer, CoverageStatus> getOldCoverages(String blobPath) {
		Map<Integer, CoverageStatus> coverages = new HashMap<>();
		ObjectId mergeBase = getPullRequest().getComparisonBase().commit();
		for (Build build: target.getProject().getBuilds(mergeBase)) {
			CoverageStats.getLineCoverages(build, blobPath, null).forEach((key, value) -> {
				coverages.merge(key, value, (v1, v2) -> v1.mergeWith(v2));
			});
		}
		return coverages;
	}

	@Override
	public Map<Integer, CoverageStatus> getNewCoverages(String blobPath) {
		Map<Integer, CoverageStatus> coverages = new HashMap<>();
		for (Build build: source.getProject().getBuilds(getPullRequest().getLatestUpdate().getHeadCommitId())) {
			CoverageStats.getLineCoverages(build, blobPath, null).forEach((key, value) -> {
				coverages.merge(key, value, (v1, v2) -> v1.mergeWith(v2));
			});
		}
		return coverages;
	}
	
	@Override
	public void onAddComment(AjaxRequestTarget target) {
		this.commentId = null;
		this.mark = null;
	}

	@Override
	public void onCommentOpened(AjaxRequestTarget target, CodeComment comment) {
		commentId = comment.getId();
		blobPath = null;
		mark = null;
	}

	@Override
	public void onCommentClosed(AjaxRequestTarget target, String blobPath) {
		this.blobPath = blobPath;
		commentId = null;
	}

	@Override
	protected boolean isPermitted() {
		return canCreatePullRequest(target.getProject(), source.getProject());
	}

	public static boolean canCreatePullRequest(Project target, Project source) {
		return SecurityUtils.canWorkOnProject(target) && SecurityUtils.canReadCode(target) && SecurityUtils.canReadCode(source);
	}

	@Override
	protected Component newProjectTitle(String componentId) {
		return new Label(componentId, "<span class='text-nowrap'>" + _T("Create Pull Request") + "</span>").setEscapeModelStrings(false);
	}
	
	@Override
	protected BookmarkablePageLink<Void> navToProject(String componentId, Project project) {
		if (project.isCodeManagement() && SecurityUtils.canReadCode(project)) 
			return new ViewStateAwarePageLink<Void>(componentId, ProjectPullRequestsPage.class, ProjectPullRequestsPage.paramsOf(project, 0));
		else
			return new ViewStateAwarePageLink<Void>(componentId, ProjectOverviewPage.class, ProjectOverviewPage.paramsOf(project.getId()));
	}

	@Override
	public List<ChatTool> getChatTools() {
		var tools = super.getChatTools();
		var request = getPullRequest();
		if (request != null && !request.isMerged()) {
			var projectId = getProject().getId();
			var oldCommitId = request.getComparisonBase().commit();
			var newCommitId = request.getLatestUpdate().getHeadCommitId();
			tools.addAll(wrapForChat(getDiffTools(projectId, oldCommitId, newCommitId, null)));
		}
		return tools;
	}
	
}
