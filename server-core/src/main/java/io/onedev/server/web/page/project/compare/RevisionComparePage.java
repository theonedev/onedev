package io.onedev.server.web.page.project.compare;

import static io.onedev.server.ai.ToolUtils.getDiffTools;
import static io.onedev.server.ai.ToolUtils.wrapForChat;
import static io.onedev.server.search.commit.Revision.Type.COMMIT;
import static io.onedev.server.web.translation.Translation._T;

import java.io.Serial;
import java.io.Serializable;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.onedev.server.model.support.CompareContext;
import jakarta.inject.Inject;

import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.form.OnChangeAjaxBehavior;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.markup.head.CssHeaderItem;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.CheckBox;
import org.apache.wicket.markup.html.link.BookmarkablePageLink;
import org.apache.wicket.markup.html.link.Link;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.LoadableDetachableModel;
import org.apache.wicket.model.Model;
import org.apache.wicket.request.cycle.RequestCycle;
import org.apache.wicket.request.mapper.parameter.PageParameters;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import com.google.common.collect.Lists;

import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.ai.ChatTool;
import io.onedev.server.codequality.CodeProblem;
import io.onedev.server.codequality.CoverageStats;
import io.onedev.server.codequality.CoverageStatus;
import io.onedev.server.codequality.ProblemReport;
import io.onedev.server.git.GitUtils;
import io.onedev.server.git.service.GitService;
import io.onedev.server.model.Build;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.search.commit.CommitQuery;
import io.onedev.server.search.commit.Revision;
import io.onedev.server.search.commit.RevisionCriteria;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.CodeCommentStatusChangeService;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.util.ProjectAndBranch;
import io.onedev.server.util.ProjectAndRevision;
import io.onedev.server.util.diff.WhitespaceOption;
import io.onedev.server.web.component.commit.list.CommitListPanel;
import io.onedev.server.web.component.diff.revision.RevisionAnnotationSupport;
import io.onedev.server.web.component.diff.revision.RevisionDiffPanel;
import io.onedev.server.web.component.link.ViewStateAwarePageLink;
import io.onedev.server.web.component.revision.AffinalRevisionPicker;
import io.onedev.server.web.component.tabbable.AjaxActionTab;
import io.onedev.server.web.component.tabbable.Tab;
import io.onedev.server.web.component.tabbable.Tabbable;
import io.onedev.server.web.page.project.ProjectPage;
import io.onedev.server.web.page.project.commits.CommitDetailPage;
import io.onedev.server.web.page.project.overview.ProjectOverviewPage;
import io.onedev.server.web.page.project.pullrequests.create.NewPullRequestPage;
import io.onedev.server.web.page.project.pullrequests.detail.activities.PullRequestActivitiesPage;
import io.onedev.server.web.util.DiffPlanarRange;
import io.onedev.server.web.util.EditParamsAware;

public class RevisionComparePage extends ProjectPage implements RevisionAnnotationSupport, EditParamsAware {

	public enum TabPanel {
		COMMITS, 
		FILE_CHANGES;

		public static TabPanel of(@Nullable String name) {
			if (name != null) {
				return valueOf(name.toUpperCase());
			} else {
				return COMMITS;
			}
		}
		
	};
	
	private static final String PARAM_LEFT = "left";
	
	private static final String PARAM_RIGHT = "right";
	
	private static final String PARAM_COMPARE_WITH_MERGE_BASE = "compare-with-merge-base";

	private static final String PARAM_SOURCE_UPDATE_PREVIEW = "source-update-preview";

	private static final String PARAM_PATH = "path";

	private static final String PARAM_BLAME = "blame";

	private static final String PARAM_WHITESPACE_OPTION = "whitespace-option";
	
	private static final String PARAM_COMMENT = "comment";
	
	private static final String PARAM_MARK = "mark";
	
	private static final String PARAM_PATH_FILTER = "path-filter";
	
	private static final String PARAM_COMMIT_QUERY = "commit-query";
	
	private static final String PARAM_TAB = "tab";
	
	private static final String TABS_ID = "tabs";
	
	private static final String TAB_PANEL_ID = "tabPanel";

	@Inject
	private GitService gitService;

	@Inject
	private CodeCommentService codeCommentService;

	@Inject
	private PullRequestService pullRequestService;

	@Inject
	private CodeCommentReplyService codeCommentReplyService;

	@Inject
	private CodeCommentStatusChangeService codeCommentStatusChangeService;
	
	private final IModel<PullRequest> requestModel;
	
	private final IModel<Collection<CodeComment>> commentsModel =
			new LoadableDetachableModel<>() {

				@Override
				protected Collection<CodeComment> load() {
					return codeCommentService.query(projectModel.getObject(),
							state.compareWithMergeBase ? mergeBase : leftCommitId, rightCommitId);
				}

			};
	
	private ObjectId mergeBase;

	private State state = new State();
	
	private ObjectId leftCommitId;
	
	private ObjectId rightCommitId;
	
	private Tabbable tabbable;

	public static RevisionComparePage.State getState(CodeComment comment, CompareContext compareContext) {
		RevisionComparePage.State state = new RevisionComparePage.State();
		state.commentId = comment.getId();
		state.compareWithMergeBase = false;
		Project project = comment.getProject();
		state.leftSide = new ProjectAndRevision(project, compareContext.getOldCommitHash());
		state.rightSide = new ProjectAndRevision(project, compareContext.getNewCommitHash());
		state.tabPanel = RevisionComparePage.TabPanel.FILE_CHANGES;
		return state;
	}
	
	public static void fillParams(PageParameters params, State state) {
		if (state.leftSide.getRevision() != null)
			params.add(PARAM_LEFT, state.leftSide.toString());
		else
			params.add(PARAM_LEFT, state.leftSide.getProjectId());
		if (state.rightSide.getRevision() != null)
			params.add(PARAM_RIGHT, state.rightSide.toString());
		else
			params.add(PARAM_RIGHT, state.rightSide.getProjectId());
		params.add(PARAM_COMPARE_WITH_MERGE_BASE, state.compareWithMergeBase);
		if (state.sourceUpdatePreview)
			params.add(PARAM_SOURCE_UPDATE_PREVIEW, true);
		if (state.blobPath != null)
			params.add(PARAM_PATH, state.blobPath);
		if (state.blame)
			params.add(PARAM_BLAME, true);
		if (state.whitespaceOption != null)
			params.add(PARAM_WHITESPACE_OPTION, state.whitespaceOption.name());
		if (state.pathFilter != null)
			params.add(PARAM_PATH_FILTER, state.pathFilter);
		if (state.commitQuery != null)
			params.add(PARAM_COMMIT_QUERY, state.commitQuery);
		if (state.commentId != null)
			params.add(PARAM_COMMENT, state.commentId);
		if (state.mark != null)
			params.add(PARAM_MARK, state.mark.toString());
		if (state.tabPanel != null)
			params.add(PARAM_TAB, state.tabPanel.name());
	}

	public static PageParameters paramsOf(Project project, State state) {
		PageParameters params = paramsOf(project);
		fillParams(params, state);
		return params;
	}

	public RevisionComparePage(PageParameters params) {
		super(params);

		var defaultRevision = getProject().getDefaultBranch();
		if (defaultRevision != null && getProject().getTagRef(defaultRevision) != null)
			defaultRevision = GitUtils.branch2ref(defaultRevision);
		
		String str = params.get(PARAM_LEFT).toString();
		if (str != null) 
			state.leftSide = new ProjectAndRevision(str);
		else if (defaultRevision != null) 
			state.leftSide = new ProjectAndRevision(getProject(), defaultRevision);
		else
			state.leftSide = new ProjectAndRevision(getProject(), null);
		
		str = params.get(PARAM_RIGHT).toString();
		if (str != null) 
			state.rightSide = new ProjectAndRevision(str);
		else if (defaultRevision != null) 
			state.rightSide = new ProjectAndRevision(getProject(), defaultRevision);
		else
			state.rightSide = new ProjectAndRevision(getProject(), null);
		
		if (!SecurityUtils.canReadCode(state.leftSide.getProject()) || !SecurityUtils.canReadCode(state.rightSide.getProject()))
			unauthorized();

		if (state.leftSide.getRevision() != null)
			leftCommitId = state.leftSide.getCommit().copy();
		if (state.rightSide.getRevision() != null)
			rightCommitId = state.rightSide.getCommit().copy();
		
		state.sourceUpdatePreview = params.get(PARAM_SOURCE_UPDATE_PREVIEW).toBoolean(false);
		state.compareWithMergeBase = !state.sourceUpdatePreview
				&& params.get(PARAM_COMPARE_WITH_MERGE_BASE).toBoolean(true);
		
		/*
		 * When compare across different projects, left revision and right revision might not 
		 * exist in same project and this cause many difficulties such as calculating changes, 
		 * recording comment revisions, or get permanent mark urls. So we add below constraint as
		 * merge base commit and right side revision are guaranteed to be both in right side 
		 * project  
		 */
		if (!state.compareWithMergeBase && !state.leftSide.getProject().equals(state.rightSide.getProject())) 
			throw new IllegalArgumentException(_T("Can only compare with common ancestor when different projects are involved"));
		
		state.pathFilter = params.get(PARAM_PATH_FILTER).toString();
		state.blobPath = params.get(PARAM_PATH).toString();
		state.mark = DiffPlanarRange.of(params.get(PARAM_MARK).toString());
		state.blame = params.get(PARAM_BLAME).toBoolean(false);
		state.whitespaceOption = WhitespaceOption.ofName(params.get(PARAM_WHITESPACE_OPTION).toString());
		state.commitQuery = params.get(PARAM_COMMIT_QUERY).toString();
		
		state.commentId = params.get(PARAM_COMMENT).toOptionalLong();
		
		requestModel = new LoadableDetachableModel<PullRequest>() {

			@Override
			protected PullRequest load() {
				if (!state.sourceUpdatePreview && state.leftSide.getBranch() != null && state.rightSide.getBranch() != null) {
					ProjectAndBranch left = new ProjectAndBranch(state.leftSide.toString());
					ProjectAndBranch right = new ProjectAndBranch(state.rightSide.toString());
					return pullRequestService.findEffective(left, right);
				} else {
					return null;
				}
			}
			
		};

		if (!state.sourceUpdatePreview && leftCommitId != null && rightCommitId != null) {
			mergeBase = gitService.getMergeBase(
					state.rightSide.getProject(), rightCommitId,
					state.leftSide.getProject(), leftCommitId);
		}
		String tab = params.get(PARAM_TAB).toString();
		state.tabPanel = tab == null && (state.blobPath != null || state.commentId != null)
				? TabPanel.FILE_CHANGES : TabPanel.of(tab);
	}
		
	@Override
	protected void onInitialize() {
		super.onInitialize();

		add(new AffinalRevisionPicker("leftRevSelector", state.leftSide.getProjectId(), state.leftSide.getRevision()) { 

			@Override
			protected void onSelect(AjaxRequestTarget target, Project project, String revision) {
				State newState = new State();
				newState.leftSide = new ProjectAndRevision(project, revision);
				newState.rightSide = state.rightSide;
				newState.blobPath = state.blobPath;
				newState.blame = state.blame;
				newState.pathFilter = state.pathFilter;
				newState.tabPanel = state.tabPanel;
				newState.whitespaceOption = state.whitespaceOption;
				newState.compareWithMergeBase = state.compareWithMergeBase;
				newState.commentId = state.commentId;
				if (state.mark != null && !state.mark.isLeftSide())
					newState.mark = state.mark;
				newState.tabPanel = state.tabPanel;

				PageParameters params = paramsOf(project, newState);
				
				/*
				 * Use below code instead of calling setResponsePage() to make sure the dropdown is 
				 * closed while creating the new page as otherwise clicking other places in original page 
				 * while new page is loading will result in ComponentNotFound issue for the dropdown 
				 * component
				 */
				String url = RequestCycle.get().urlFor(RevisionComparePage.class, params).toString();
				target.appendJavaScript(String.format("window.location.href='%s';", url));
			}
			
		});
		
		CheckBox checkBox = new CheckBox("compareWithMergeBase", Model.of(state.compareWithMergeBase)) {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(!state.sourceUpdatePreview && mergeBase != null && !mergeBase.equals(leftCommitId));
			}
			
		};
		checkBox.add(new OnChangeAjaxBehavior() {

			@Override
			protected void onUpdate(AjaxRequestTarget target) {
				State newState = new State();
				newState.leftSide = state.leftSide;
				newState.rightSide = state.rightSide;
				newState.blobPath = state.blobPath;
				newState.blame = state.blame;
				newState.whitespaceOption = state.whitespaceOption;
				newState.compareWithMergeBase = !state.compareWithMergeBase;
				newState.commentId = state.commentId;
				if (state.mark != null && !state.mark.isLeftSide())
					newState.mark = state.mark;
				newState.tabPanel = state.tabPanel;
				
				PageParameters params = RevisionComparePage.paramsOf(projectModel.getObject(), newState);
				
				// Refer to comments in left revision picker for not using setResponsePage 
				String url = RequestCycle.get().urlFor(RevisionComparePage.class, params).toString();
				target.appendJavaScript(String.format("window.location.href='%s';", url));
			}
			
		});
		add(checkBox);

		String tooltip;
		if (!state.leftSide.getProject().equals(state.rightSide.getProject())) {
			checkBox.add(AttributeAppender.append("disabled", "disabled"));
			tooltip = _T("Can only compare with common ancestor when different projects are involved");
		} else {
			tooltip = _T("Check this to compare right side with common ancestor of left and right");
		}
		
		add(new WebMarkupContainer("mergeBaseTooltip").add(AttributeAppender.append("data-tippy-content", tooltip)));

		if (state.leftSide.getRevision() != null) {
			PageParameters params = CommitDetailPage.paramsOf(state.leftSide.getProject(), state.leftSide.getCommit().name());
			Link<Void> leftCommitLink = new ViewStateAwarePageLink<Void>("leftCommitLink", CommitDetailPage.class, params);
			leftCommitLink.add(new Label("message", state.leftSide.getCommit().getShortMessage()));
			add(leftCommitLink);
		} else {
			WebMarkupContainer leftCommitLink = new WebMarkupContainer("leftCommitLink");
			leftCommitLink.add(new WebMarkupContainer("message"));
			add(leftCommitLink.setVisible(false));
		}

		if (state.rightSide.getRevision() != null) {
			PageParameters params = CommitDetailPage.paramsOf(state.rightSide.getProject(), state.rightSide.getCommit().name());
			Link<Void> rightCommitLink = new ViewStateAwarePageLink<Void>("rightCommitLink", CommitDetailPage.class, params);
			rightCommitLink.add(new Label("message", state.rightSide.getCommit().getShortMessage()));
			add(rightCommitLink);
		} else {
			WebMarkupContainer rightCommitLink = new WebMarkupContainer("rightCommitLink");
			rightCommitLink.add(new WebMarkupContainer("message"));
			add(rightCommitLink.setVisible(false));
		}
		
		add(new AffinalRevisionPicker("rightRevSelector", 
				state.rightSide.getProjectId(), state.rightSide.getRevision()) { 

			@Override
			protected void onSelect(AjaxRequestTarget target, Project project, String revision) {
				State newState = new State();
				newState.leftSide = state.leftSide;
				newState.rightSide = new ProjectAndRevision(project, revision);
				newState.blobPath = state.blobPath;
				newState.blame = state.blame;
				newState.pathFilter = state.pathFilter;
				newState.tabPanel = state.tabPanel;
				newState.whitespaceOption = state.whitespaceOption;
				newState.compareWithMergeBase = state.compareWithMergeBase;
				newState.commentId = state.commentId;
				if (state.mark != null && state.mark.isLeftSide() && !state.compareWithMergeBase)
					newState.mark = state.mark;
				newState.tabPanel = state.tabPanel;
				
				PageParameters params = paramsOf(getProject(), newState);
				setResponsePage(RevisionComparePage.class, params);
			}
			
		});
		
		add(new Link<Void>("swap") {

			@Override
			public void onClick() {
				State newState = new State();
				newState.leftSide = state.rightSide;
				newState.rightSide = state.leftSide;
				newState.blobPath = state.blobPath;
				newState.blame = state.blame;
				newState.pathFilter = state.pathFilter;
				newState.tabPanel = state.tabPanel;
				newState.whitespaceOption = state.whitespaceOption;
				newState.compareWithMergeBase = state.compareWithMergeBase;
				newState.commentId = state.commentId;
				if (state.mark != null) {
					if (!state.compareWithMergeBase)
						newState.mark = new DiffPlanarRange(!state.mark.isLeftSide(), state.mark);
					else if (state.mark.isLeftSide())
						newState.mark = state.mark;
				}
				
				setResponsePage(RevisionComparePage.class,paramsOf(newState.leftSide.getProject(), newState));
			}

		});
		
		add(new Link<Void>("createRequest") {

			@Override
			public void onClick() {
				ProjectAndBranch left = new ProjectAndBranch(state.leftSide.toString());
				ProjectAndBranch right = new ProjectAndBranch(state.rightSide.toString());
				setResponsePage(NewPullRequestPage.class, NewPullRequestPage.paramsOf(left.getProject(), left, right));
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				
				setVisible(!state.sourceUpdatePreview && getLoginUser() != null
						&& mergeBase != null && !mergeBase.equals(rightCommitId)
						&& state.leftSide.getBranch() != null && state.rightSide.getBranch() != null
						&& NewPullRequestPage.canCreatePullRequest(state.leftSide.getProject(), state.rightSide.getProject())
						&& requestModel.getObject() == null);
			}
			
		});
		
		add(new WebMarkupContainer("effectiveRequest") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				
				PullRequest request = requestModel.getObject();
				setVisible(request != null && (request.isOpen() || !request.isMergedIntoTarget()));
			}

			@Override
			protected void onInitialize() {
				super.onInitialize();

				add(new Label("description", new LoadableDetachableModel<String>() {

					@Override
					protected String load() {
						var request = requestModel.getObject();
						var link = String.format("<a href='%s'>%s</a>", RequestCycle.get().urlFor(PullRequestActivitiesPage.class, PullRequestActivitiesPage.paramsOf(request)), "#" + request.getNumber());
						if (request.isOpen())
							return MessageFormat.format(_T("This change is already opened for merge by pull request {0}"), link);
						else 
							return MessageFormat.format(_T("This change is squashed/rebased onto base branch via pull request {0}"), link);
					}
					
				}).setEscapeModelStrings(false));								
			}
			
		});
		
		add(new WebMarkupContainer("revisionNotSpecified") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(leftCommitId == null || rightCommitId == null);
			}
			
		});
		
		add(new WebMarkupContainer("unrelatedHistory") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(leftCommitId != null && rightCommitId != null && !canCompare());
			}
			
		});
		
		if (canCompare()) {
			List<Tab> tabs = new ArrayList<>();
			
			tabs.add(new AjaxActionTab(Model.of(_T("Commits"))) {
				
				@Override
				public boolean isSelected() {
					return state.tabPanel == null || state.tabPanel == TabPanel.COMMITS;
				}

				@Override
				protected void onSelect(AjaxRequestTarget target, Component tabLink) {
					state.tabPanel = TabPanel.COMMITS;
					newTabPanel(target);
					pushState(target);
					resizeWindow(target);
				}
				
			});

			tabs.add(new AjaxActionTab(Model.of(_T("File Changes"))) {
				
				@Override
				public boolean isSelected() {
					return state.tabPanel == TabPanel.FILE_CHANGES;
				}
				
				@Override
				protected void onSelect(AjaxRequestTarget target, Component tabLink) {
					state.tabPanel = TabPanel.FILE_CHANGES;
					newTabPanel(target);
					pushState(target);
					resizeWindow(target);
				}
				
			});

			add(tabbable = new Tabbable(TABS_ID, tabs));

			newTabPanel(null);
		} else {
			add(new WebMarkupContainer(TABS_ID).setVisible(false));
			add(new WebMarkupContainer(TAB_PANEL_ID).setVisible(false));
		}
		
		setOutputMarkupId(true);
	}
	
	private boolean canCompare() {
		return mergeBase != null || (state.sourceUpdatePreview && leftCommitId != null && rightCommitId != null);
	}

	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(CssHeaderItem.forReference(
				new io.onedev.server.web.asset.revisioncompare.RevisionCompareCssResourceReference()));
		response.render(CssHeaderItem.forReference(new RevisionCompareCssResourceReference()));
	}

	private RevisionDiffPanel getRevisionDiff() {
		return (RevisionDiffPanel) get(TAB_PANEL_ID);
	}

	private void newTabPanel(@Nullable AjaxRequestTarget target) {
		IModel<Project> projectModel = new LoadableDetachableModel<Project>() {

			@Override
			protected Project load() {
				Project project = state.rightSide.getProject();
				if (state.leftSide.getProject().equals(state.rightSide.getProject()))
					project.cacheObjectId(state.leftSide.getRevision(), leftCommitId);
				project.cacheObjectId(state.rightSide.getRevision(), rightCommitId);
				return project;
			}
			
		};
		WebMarkupContainer tabPanel;
		switch (state.tabPanel) {
		case FILE_CHANGES:
			IModel<Boolean> blameModel = new IModel<>() {

				@Override
				public void detach() {
				}

				@Override
				public Boolean getObject() {
					return state.blame;
				}

				@Override
				public void setObject(Boolean blame) {
					state.blame = blame;
					pushState(RequestCycle.get().find(AjaxRequestTarget.class).orElse(null));
				}
				
			};
			
			IModel<String> pathFilterModel = new IModel<String>() {

				@Override
				public void detach() {
				}

				@Override
				public String getObject() {
					return state.pathFilter;
				}

				@Override
				public void setObject(String object) {
					state.pathFilter = object;
					state.commentId = null;
					state.blobPath = null;
					state.mark = null;
					pushState(RequestCycle.get().find(AjaxRequestTarget.class).orElse(null));
				}
				
			};
			IModel<WhitespaceOption> whitespaceOptionModel = new IModel<WhitespaceOption>() {

				@Override
				public void detach() {
				}

				@Override
				public WhitespaceOption getObject() {
					if (state.whitespaceOption != null) {
						return state.whitespaceOption;
					} else if (getOpenComment() != null) {
						return getOpenComment().getCompareContext().getWhitespaceOption();
					} else {
						return null;
					}
				}

				@Override
				public void setObject(WhitespaceOption object) {
					state.whitespaceOption = object;
					pushState(RequestCycle.get().find(AjaxRequestTarget.class).orElse(null));
				}

			};
			
			tabPanel = new RevisionDiffPanel(TAB_PANEL_ID, 
					state.compareWithMergeBase?mergeBase.name():state.leftSide.getRevision(), 
					state.rightSide.getRevision(), state.blobPath, state.mark, pathFilterModel,
					whitespaceOptionModel, blameModel, state.sourceUpdatePreview ? null : this) {
				
				@Override
				protected void onChangeSelected(AjaxRequestTarget target, String blobPath) {
					state.blobPath = blobPath;
					state.commentId = null;
					state.mark = null;
					pushState(target);
				}

				@Override
				protected void onMark(AjaxRequestTarget target, String blobPath, DiffPlanarRange mark) {
					state.blobPath = blobPath;
					state.mark = mark;
					pushState(target);
				}

				@Override
				protected String getMarkUrl(String blobPath, DiffPlanarRange mark) {
					if (state.sourceUpdatePreview)
						return null;
					State markState = new State();
					markState.leftSide = new ProjectAndRevision(state.rightSide.getProject(),
							(state.compareWithMergeBase ? mergeBase : leftCommitId).name());
					markState.rightSide = new ProjectAndRevision(state.rightSide.getProject(), rightCommitId.name());
					markState.blobPath = blobPath;
					markState.mark = mark;
					markState.blame = state.blame;
					markState.pathFilter = state.pathFilter;
					markState.tabPanel = TabPanel.FILE_CHANGES;
					markState.whitespaceOption = state.whitespaceOption;
					markState.compareWithMergeBase = false;
					return urlFor(RevisionComparePage.class, paramsOf(markState.rightSide.getProject(), markState)).toString();
				}

				@Override
				protected Project getProject() {
					return projectModel.getObject();
				}

			};
			break;
		default:
			var commitBase = state.sourceUpdatePreview ? leftCommitId : mergeBase;
			boolean includeLeft = !state.compareWithMergeBase && !commitBase.equals(leftCommitId);
			tabPanel = new CommitListPanel(TAB_PANEL_ID, new IModel<String>() {

				@Override
				public void detach() {
				}

				@Override
				public String getObject() {
					return state.commitQuery;
				}

				@Override
				public void setObject(String object) {
					state.commitQuery = object;
					pushState(RequestCycle.get().find(AjaxRequestTarget.class).orElse(null));
				}
				
			}) {

				@Override
				protected CommitQuery getBaseQuery() {
					List<Revision> revisions = new ArrayList<>();
					
					revisions.add(new Revision(COMMIT, commitBase.name(), true));
					revisions.add(new Revision(COMMIT, rightCommitId.name(), false));
					if (includeLeft)
						revisions.add(new Revision(COMMIT, leftCommitId.name(), false));
					return new CommitQuery(Lists.newArrayList(new RevisionCriteria(revisions)));
				}

				@Override
				protected Project getProject() {
					return state.rightSide.getProject();
				}
				
			};
			
			if (includeLeft)
				tabPanel.add(AttributeAppender.append("class", "with-merge-base"));
			
			break;
		}
		tabPanel.setOutputMarkupId(true);
		if (target != null) {
			replace(tabPanel);
			target.add(tabPanel);
		} else {
			add(tabPanel);
		}
	}
	
	private void pushState(AjaxRequestTarget target) {
		PageParameters params = paramsOf(getProject(), state);
		CharSequence url = RequestCycle.get().urlFor(RevisionComparePage.class, params);
		pushState(target, url.toString(), state);
	}

	@Override
	protected void onPopState(AjaxRequestTarget target, Serializable data) {
		super.onPopState(target, data);
		
		state = (State) data;
		newTabPanel(target);
		target.add(tabbable);
	}
	
	@Override
	protected void onDetach() {
		if (getProject().getDefaultBranch() != null)
			requestModel.detach();
		commentsModel.detach();
		super.onDetach();
	}

	@Override
	protected boolean isPermitted() {
		return SecurityUtils.canReadCode(getProject());
	}
	
	public static class State implements Serializable {

		@Serial
		private static final long serialVersionUID = 1L;
		
		public ProjectAndRevision leftSide;
		
		public ProjectAndRevision rightSide;
		
		public boolean compareWithMergeBase = true;

		public boolean sourceUpdatePreview;

		@Nullable
		public WhitespaceOption whitespaceOption;
		
		@Nullable
		public TabPanel tabPanel;
		
		@Nullable
		public String commitQuery;

		@Nullable
		public String blobPath;

		public boolean blame;

		@Nullable
		public String pathFilter;
		
		@Nullable
		public Long commentId;
		
		@Nullable
		public DiffPlanarRange mark;
		
		public State() {
		}
		
		public State(State state) {
			leftSide = state.leftSide;
			rightSide = state.rightSide;
			compareWithMergeBase = state.compareWithMergeBase;
			sourceUpdatePreview = state.sourceUpdatePreview;
			whitespaceOption = state.whitespaceOption;
			blobPath = state.blobPath;
			blame = state.blame;
			pathFilter = state.pathFilter;
			commentId = state.commentId;
			mark = state.mark;
			tabPanel = state.tabPanel;
		}
		
	}

	@Override
	public CodeComment getOpenComment() {
		if (state.commentId != null)
			return codeCommentService.load(state.commentId);
		else
			return null;
	}

	@Override
	public void onCommentOpened(AjaxRequestTarget target, CodeComment comment) {
		state.commentId = comment.getId();
		state.blobPath = null;
		state.mark = null;
		pushState(target);
	}

	@Override
	public void onCommentClosed(AjaxRequestTarget target, String blobPath) {
		state.blobPath = blobPath;
		state.commentId = null;
		pushState(target);
	}
	
	@Override
	protected String getRobotsMeta() {
		return "noindex,nofollow";
	}
	
	@Override
	public void onAddComment(AjaxRequestTarget target) {
		state.commentId = null;
		state.mark = null;
		pushState(target);
	}

	@Override
	public PageParameters getParamsBeforeEdit() {
		return paramsOf(getProject(), state);
	}

	@Override
	public PageParameters getParamsAfterEdit() {
		// A branch may advance when the edit is committed, so keep the comparison and file without the old range.
		PageParameters params = getParamsBeforeEdit();
		params.remove(PARAM_MARK);
		return params;
	}

	@Override
	protected Component newProjectTitle(String componentId) {
		return new Label(componentId, _T("Code Compare"));
	}

	@Override
	public Map<CodeComment, PlanarRange> getOldComments(String blobPath) {
		Map<CodeComment, PlanarRange> oldComments = new HashMap<>();
		for (CodeComment comment: commentsModel.getObject()) {
			ObjectId oldCommitId = state.compareWithMergeBase?mergeBase:leftCommitId;
			if (comment.getMark().getCommitId().equals(oldCommitId)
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
			if (comment.getMark().getCommitId().equals(rightCommitId)
					&& comment.getMark().getPath().equals(blobPath)) {
				newComments.put(comment, comment.getMark().getRange());
			}
		}
		return newComments;
	}

	@Override
	public Collection<CodeProblem> getOldProblems(String blobPath) {
		Set<CodeProblem> problems = new HashSet<>();
		ObjectId oldCommitId = state.compareWithMergeBase?mergeBase:leftCommitId;
		for (Build build: state.leftSide.getProject().getBuilds(oldCommitId)) {
			problems.addAll(ProblemReport.getCodeProblems(build, blobPath, null));
		}
		return problems;
	}

	@Override
	public Collection<CodeProblem> getNewProblems(String blobPath) {
		Set<CodeProblem> problems = new HashSet<>();
		for (Build build: state.rightSide.getProject().getBuilds(rightCommitId)) {
			problems.addAll(ProblemReport.getCodeProblems(build, blobPath, null));
		}
		return problems;
	}

	@Override
	public Map<Integer, CoverageStatus> getOldCoverages(String blobPath) {
		Map<Integer, CoverageStatus> coverages = new HashMap<>();
		ObjectId oldCommitId = state.compareWithMergeBase?mergeBase:leftCommitId;
		for (Build build: state.leftSide.getProject().getBuilds(oldCommitId)) {
			CoverageStats.getLineCoverages(build, blobPath, null).forEach((key, value) -> {
				coverages.merge(key, value, (v1, v2) -> v1.mergeWith(v2));
			});
		}
		return coverages;
	}

	@Override
	public Map<Integer, CoverageStatus> getNewCoverages(String blobPath) {
		Map<Integer, CoverageStatus> coverages = new HashMap<>();
		for (Build build: state.rightSide.getProject().getBuilds(rightCommitId)) {
			CoverageStats.getLineCoverages(build, blobPath, null).forEach((key, value) -> {
				coverages.merge(key, value, (v1, v2) -> v1.mergeWith(v2));
			});
		}
		return coverages;
	}
	
	@Override
	protected String getPageTitle() {
		return _T("Code Compare") + " - " + getProject().getPath();
	}
	
	@Override
	protected BookmarkablePageLink<Void> navToProject(String componentId, Project project) {
		if (project.isCodeManagement() && SecurityUtils.canReadCode(project)) 
			return new ViewStateAwarePageLink<Void>(componentId, RevisionComparePage.class, RevisionComparePage.paramsOf(project));
		else
			return new ViewStateAwarePageLink<Void>(componentId, ProjectOverviewPage.class, ProjectOverviewPage.paramsOf(project.getId()));
	}

	@Override
	public List<ChatTool> getChatTools() {
		var tools = super.getChatTools();
		if (canCompare()) {
			var projectId = getProject().getId();
			var oldCommitId = state.compareWithMergeBase?mergeBase:state.leftSide.getCommit().copy();
			var newCommitId = state.rightSide.getCommit().copy();
			tools.addAll(wrapForChat(getDiffTools(projectId, oldCommitId, newCommitId, null)));
		}
		return tools;
	}
	
}
