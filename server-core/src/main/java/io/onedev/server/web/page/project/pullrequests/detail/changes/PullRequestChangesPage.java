package io.onedev.server.web.page.project.pullrequests.detail.changes;

import static io.onedev.server.ai.ToolUtils.getDiffTools;
import static io.onedev.server.ai.ToolUtils.wrapForChat;
import static io.onedev.server.web.translation.Translation._T;
import static org.apache.wicket.ajax.attributes.CallbackParameter.explicit;

import java.io.Serial;
import java.io.Serializable;
import java.text.MessageFormat;
import java.util.*;

import jakarta.inject.Inject;
import org.apache.commons.lang3.tuple.ImmutableTriple;
import org.apache.wicket.AttributeModifier;
import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.attributes.AjaxRequestAttributes;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.core.request.handler.IPartialPageRequestHandler;
import org.apache.wicket.markup.ComponentTag;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.head.JavaScriptHeaderItem;
import org.apache.wicket.markup.head.OnDomReadyHeaderItem;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.list.ListItem;
import org.apache.wicket.markup.html.list.ListView;
import org.apache.wicket.markup.html.panel.Fragment;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.LoadableDetachableModel;
import org.apache.wicket.request.cycle.RequestCycle;
import org.apache.wicket.request.mapper.parameter.PageParameters;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.revwalk.RevCommit;
import org.jspecify.annotations.Nullable;

import com.google.common.collect.Sets;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.OneDev;
import io.onedev.server.ai.ChatTool;
import io.onedev.server.codequality.BlobTarget;
import io.onedev.server.codequality.CodeProblem;
import io.onedev.server.codequality.CoverageStats;
import io.onedev.server.codequality.CoverageStatus;
import io.onedev.server.codequality.ProblemReport;
import io.onedev.server.git.BlobIdent;
import io.onedev.server.git.GitUtils;
import io.onedev.server.git.service.GitService;
import io.onedev.server.model.Build;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.ReviewedFile;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.ReviewedFileService;
import io.onedev.server.util.diff.DiffUtils;
import io.onedev.server.util.diff.WhitespaceOption;
import io.onedev.server.web.ajaxlistener.ConfirmLeaveListener;
import io.onedev.server.web.behavior.AbstractPostAjaxBehavior;
import io.onedev.server.web.behavior.ChangeObserver;
import io.onedev.server.web.component.diff.revision.RevisionAnnotationSupport;
import io.onedev.server.web.component.diff.revision.RevisionDiffPanel;
import io.onedev.server.web.component.diff.revision.RevisionDiffReviewSupport;
import io.onedev.server.web.component.floating.AlignPlacement;
import io.onedev.server.web.component.floating.FloatingPanel;
import io.onedev.server.web.component.link.DropdownLink;
import io.onedev.server.web.component.link.ViewStateAwarePageLink;
import io.onedev.server.web.page.project.blob.ProjectBlobPage;
import io.onedev.server.web.page.project.pullrequests.detail.PullRequestDetailPage;
import io.onedev.server.web.util.DiffPlanarRange;
import io.onedev.server.web.util.EditParamsAware;

public class PullRequestChangesPage extends PullRequestDetailPage implements RevisionAnnotationSupport, EditParamsAware {

	public static final String PARAM_SINCE_UPDATE = "since-update";
	
	public static final String PARAM_UNTIL_UPDATE = "until-update";

	private static final String PARAM_PATH = "path";

	private static final String PARAM_BLAME = "blame";

	private static final String PARAM_WHITESPACE_OPTION = "whitespace-option";
	
	private static final String PARAM_PATH_FILTER = "path-filter";
	
	public static final String PARAM_COMMENT = "comment";
	
	private static final String PARAM_MARK = "mark";

	private PullRequest.UpdateComparison comparison;

	@Inject
	private GitService gitService;

	@Inject
	private ReviewedFileService reviewedFileService;

	private State state = new State();

	private final IModel<Map<CodeComment, PlanarRange>> oldCommentsModel = 
			new LoadableDetachableModel<Map<CodeComment, PlanarRange>>() {

		@Override
		protected Map<CodeComment, PlanarRange> load() {
			Map<CodeComment, PlanarRange> oldComments = new HashMap<>();
			for (CodeComment comment: getVisibleCodeComments()) {
				if (!newCommentsModel.getObject().containsKey(comment)) {
					PlanarRange mappedRange = mapRange(comment, comparison.base().commit());
					if (mappedRange != null)
						oldComments.put(comment, mappedRange);
				}
			}
			return oldComments;
		}
		
	};
	
	private final IModel<Map<CodeComment, PlanarRange>> newCommentsModel = 
			new LoadableDetachableModel<Map<CodeComment, PlanarRange>>() {

		@Override
		protected Map<CodeComment, PlanarRange> load() {
			Map<CodeComment, PlanarRange> newComments = new HashMap<>();
			for (CodeComment comment: getVisibleCodeComments()) {
				PlanarRange mappedRange = mapRange(comment, ObjectId.fromString(comparison.newCommitHash()));
				if (mappedRange != null)
					newComments.put(comment, mappedRange);
			}
			return newComments;
		}
		
	};
	
	private final IModel<Map<String, ReviewedFile>> reviewedFilesModel = new LoadableDetachableModel<>() {

		@Override
		protected Map<String, ReviewedFile> load() {
			return reviewedFileService.query(getLoginUser(), comparison.newCommitHash());
		}
		
	};
	
	private transient Map<ImmutableTriple<ObjectId, ObjectId, String>, Map<Integer, Integer>> lineMappingCache;
	
	public PullRequestChangesPage(PageParameters params) {
		super(params);

		state.commentId = params.get(PARAM_COMMENT).toOptionalLong();
		state.readUpdates(getPullRequest(), params, getOpenComment());
		state.blobPath = params.get(PARAM_PATH).toString();
		state.mark = DiffPlanarRange.of(params.get(PARAM_MARK).toString());

		state.blame = params.get(PARAM_BLAME).toBoolean(false);
		state.pathFilter = params.get(PARAM_PATH_FILTER).toString();
		state.whitespaceOption = WhitespaceOption.ofName(params.get(PARAM_WHITESPACE_OPTION).toString());
	}

	@Nullable
	private PullRequestUpdate getReviewedUpdate() {
		var user = getLoginUser();
		var review = user != null ? getPullRequest().getReview(user) : null;
		return review != null ? review.getUpdate() : null;
	}

	@Override
	protected String getRobotsMeta() {
		return "noindex,nofollow";
	}
	
	@Nullable
	private PlanarRange mapRange(CodeComment comment, ObjectId commitId) {
		Map<Integer, Integer> lineMapping = getLineMapping(
				comment.getMark().getCommitId(),
				commitId, comment.getMark().getPath());
		return DiffUtils.mapRange(lineMapping, comment.getMark().getRange());
	}
	
	private Map<Integer, Integer> getLineMapping(ObjectId oldCommitId, ObjectId newCommitId, String blobPath) {
		if (lineMappingCache == null)
			lineMappingCache = new HashMap<>();
		ImmutableTriple<ObjectId, ObjectId, String> key = 
				new ImmutableTriple<>(oldCommitId, newCommitId, blobPath);
		Map<Integer, Integer> lineMapping = lineMappingCache.get(key);
		if (lineMapping == null) {
			BlobIdent newBlobIdent = new BlobIdent(newCommitId.name(), blobPath, FileMode.REGULAR_FILE.getBits());
			List<String> newLines = getProject().readLines(newBlobIdent, WhitespaceOption.DO_NOT_IGNORE, false);
			if (newLines != null) {
				BlobIdent oldBlobIdent = new BlobIdent(oldCommitId.name(), blobPath, FileMode.REGULAR_FILE.getBits());
				List<String> oldLines = getProject().readLines(oldBlobIdent, WhitespaceOption.DO_NOT_IGNORE, true);
				if (oldLines != null) 
					lineMapping = DiffUtils.mapLines(oldLines, newLines);
				else 
					lineMapping = new HashMap<>();
			} else {
				lineMapping = new HashMap<>();
			}
			lineMappingCache.put(key, lineMapping);
		}
		return lineMapping;
	}

	private void selectUpdates(AjaxRequestTarget target, WebMarkupContainer fragment, int sinceUpdate, int untilUpdate) {
		state.sinceUpdateNumber = sinceUpdate;
		state.untilUpdateNumber = untilUpdate;
		state.blobPath = null;
		state.mark = null;
		state.commentId = null;
		newRevisionDiff(target, fragment);
		target.add(fragment.get("changesHead"));
		pushState(target);
	}

	private abstract static class UpdateLink extends AjaxLink<Void> {

		UpdateLink(String id) {
			super(id);
		}

		@Override
		protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
			super.updateAjaxAttributes(attributes);
			attributes.getAjaxCallListeners().add(new ConfirmLeaveListener());
		}
	}

	private AjaxLink<Void> newNavigationLink(String id, WebMarkupContainer fragment, int step) {
		return new UpdateLink(id) {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				int updateNumber = state.untilUpdateNumber + step;
				setEnabled(updateNumber > 0 && updateNumber <= getPullRequest().getUpdates().size());
			}

			@Override
			protected void onComponentTag(ComponentTag tag) {
				super.onComponentTag(tag);
				if (!isEnabled())
					tag.put("disabled", "disabled");
			}

			@Override
			public void onClick(AjaxRequestTarget target) {
				int updateNumber = state.untilUpdateNumber + step;
				selectUpdates(target, fragment, updateNumber - 1, updateNumber);
			}
		};
	}

	private boolean isAllChanges() {
		return state.sinceUpdateNumber == 0 && state.untilUpdateNumber == getPullRequest().getUpdates().size();
	}

	private String getRangeLabel() {
		if (isAllChanges())
			return _T("All changes");
		int from = state.sinceUpdateNumber + 1;
		int to = state.untilUpdateNumber;
		if (from == to)
			return getUpdateLabel(to);
		return MessageFormat.format(_T("Updates #{0} – #{1}"), String.valueOf(from), String.valueOf(to));
	}

	private String getUpdateLabel(int number) {
		return MessageFormat.format(_T("Update #{0}"), String.valueOf(number));
	}

	private Component newChangesContainer() {
		var fragment = new Fragment("content", "changesFrag", this);
		var head = new WebMarkupContainer("changesHead");
		fragment.add(head);
		head.add(new ChangeObserver() {

			@Override
			public Collection<String> findObservables() {
				return Sets.newHashSet(PullRequest.getChangeObservable(getPullRequest().getId()));
			}
		});
		head.setOutputMarkupId(true);
		head.add(newNavigationLink("prevUpdate", fragment, -1));
		head.add(newNavigationLink("nextUpdate", fragment, 1));

		var selector = new DropdownLink("comparingUpdates", new AlignPlacement(50, 100, 50, 0), true, false) {

			@Override
			protected Component newContent(String id, FloatingPanel dropdown) {
				var callback = new AbstractPostAjaxBehavior() {

					@Override
					protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
						super.updateAjaxAttributes(attributes);
						attributes.getAjaxCallListeners().add(new ConfirmLeaveListener());
					}

					@Override
					protected void respond(AjaxRequestTarget target) {
						var params = RequestCycle.get().getRequest().getPostParameters();
						selectUpdates(target, fragment, params.getParameterValue("from").toInt(),
								params.getParameterValue("to").toInt() + 1);
						dropdown.close();
					}
				};
				var content = new Fragment(id, "updatesFrag", PullRequestChangesPage.this) {

					@Override
					public void renderHead(IHeaderResponse response) {
						super.renderHead(response);
						var script = String.format("onedev.server.requestChanges.initUpdateSelector(%s, %d, %d);",
								callback.getCallbackFunction(explicit("from"), explicit("to")),
								state.sinceUpdateNumber, state.untilUpdateNumber - 1);
						response.render(OnDomReadyHeaderItem.forScript(script));
					}
				};
				content.add(callback);
				content.add(new UpdateLink("allChanges") {

					@Override
					public void onClick(AjaxRequestTarget target) {
						selectUpdates(target, fragment, 0, getPullRequest().getUpdates().size());
						dropdown.close();
					}
				});
				content.add(new UpdateLink("changesSinceLastReview") {

					@Override
					protected void onConfigure() {
						super.onConfigure();
						var reviewed = getReviewedUpdate();
						setVisible(reviewed != null && !reviewed.equals(getPullRequest().getLatestUpdate()));
					}

					@Override
					public void onClick(AjaxRequestTarget target) {
						var updates = getPullRequest().getSortedUpdates();
						selectUpdates(target, fragment, updates.indexOf(getReviewedUpdate()) + 1, updates.size());
						dropdown.close();
					}
				});
				content.add(new ListView<PullRequestUpdate>("updates", LoadableDetachableModel.of(
						() -> getPullRequest().getSortedUpdates())) {

					private transient List<RevCommit> heads;

					@Override
					protected void onBeforeRender() {
						heads = gitService.getCommits(getProject(), getList().stream()
								.map(PullRequestUpdate::getHeadCommitId).toList());
						super.onBeforeRender();
					}

					@Override
					protected void populateItem(ListItem<PullRequestUpdate> item) {
						var update = item.getModelObject();
						var subject = heads.get(item.getIndex()).getShortMessage();
						item.add(new Label("number", getUpdateLabel(item.getIndex() + 1)));
						item.add(new Label("hash", GitUtils.abbreviateSHA(update.getHeadCommitHash())));
						item.add(new Label("subject", subject).add(AttributeModifier.replace("title", subject)));

						var root = new BlobIdent(update.getHeadCommitHash(), null, FileMode.TYPE_TREE);
						var browseState = new ProjectBlobPage.State(root);
						browseState.requestId = getPullRequest().getId();
						item.add(new ViewStateAwarePageLink<Void>("browseFiles", ProjectBlobPage.class,
								ProjectBlobPage.paramsOf(getProject(), browseState)));
					}
				});
				return content;
			}
		};
		selector.add(new Label("label", (IModel<String>) this::getRangeLabel));
		head.add(selector);
		var selectedUpdates = new WebMarkupContainer("selectedUpdates");
		selectedUpdates.add(new UpdateLink("fullChanges") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				selectUpdates(target, fragment, 0, getPullRequest().getUpdates().size());
			}
		});
		var conflicts = new WebMarkupContainer("conflicts");
		var warnings = new WebMarkupContainer("warnings") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				selectedUpdates.setVisible(!isAllChanges());
				conflicts.setVisible(!comparison.base().clean());
				setVisible(selectedUpdates.isVisible() || conflicts.isVisible());
			}
		};
		warnings.add(selectedUpdates, conflicts);
		head.add(warnings);
		newRevisionDiff(null, fragment);
		return fragment;
	}

	private void newContent(@Nullable IPartialPageRequestHandler handler) {
		Component content;
		if (state.createdCommitHash != null) {
			content = new Fragment("content", "waitingFrag", this);
			content.add(new ChangeObserver() {

				@Override
				public Collection<String> findObservables() {
					return Sets.newHashSet(PullRequest.getChangeObservable(getPullRequest().getId()));
				}

				@Override
				public void onObservableChanged(IPartialPageRequestHandler handler, Collection<String> changedObservables) {
					// Render the diff over HTTP so it can read the browser's display preferences including split mode.
					if (getPullRequest().getUpdateNumber(state.createdCommitHash) != 0)
						handler.appendJavaScript("window.location.reload();");
				}
				
			});
		} else { 
			content = newChangesContainer();
		}
		content.setOutputMarkupId(true);
		if (handler != null) {
			replace(content);
			handler.add(content);
		} else {
			add(content);
		}
	}
	
	@Override
	protected void onInitialize() {
		super.onInitialize();
		newContent(null);
	}

	@Override
	public void onDetach() {
		oldCommentsModel.detach();
		newCommentsModel.detach();
		reviewedFilesModel.detach();
		super.onDetach();
	}
	
	public static PageParameters paramsOf(PullRequest request, int sinceUpdate, int untilUpdate) {
		State state = new State();
		state.sinceUpdateNumber = sinceUpdate;
		state.untilUpdateNumber = untilUpdate;
		return paramsOf(request, state);
	}

	public static State getState(CodeComment comment) {
		State state = new State();
		state.commentId = comment.getId();
		state.setCommentUpdates(comment);
		return state;
	}
	
	public static PageParameters paramsOf(PullRequest request, State state) {
		PageParameters params = PullRequestDetailPage.paramsOf(request);
		fillParams(params, state);
		return params;
	}
	
	public static void fillParams(PageParameters params, State state) {
		params.add(PARAM_SINCE_UPDATE, state.sinceUpdateNumber);
		if (state.createdCommitHash != null)
			params.add(ProjectBlobPage.PARAM_CREATED_COMMIT, state.createdCommitHash);
		else
			params.add(PARAM_UNTIL_UPDATE, state.untilUpdateNumber);
		if (state.blobPath != null)
			params.add(PARAM_PATH, state.blobPath);
		if (state.blame)
			params.add(PARAM_BLAME, true);
		if (state.whitespaceOption != null)
			params.add(PARAM_WHITESPACE_OPTION, state.whitespaceOption.name());
		if (state.pathFilter != null)
			params.add(PARAM_PATH_FILTER, state.pathFilter);
		if (state.commentId != null)
			params.add(PARAM_COMMENT, state.commentId);
		if (state.mark != null)
			params.add(PARAM_MARK, state.mark.toString());
	}
	
	@Override
	protected void onPopState(AjaxRequestTarget target, Serializable data) {
		super.onPopState(target, data);

		state = (State) data;
		newContent(target);
	}
	
	private void pushState(IPartialPageRequestHandler partialPageRequestHandler) {
		PageParameters params = paramsOf(getPullRequest(), state);
		CharSequence url = RequestCycle.get().urlFor(PullRequestChangesPage.class, params);
		pushState(partialPageRequestHandler, url.toString(), state);
	}
		
	private void newRevisionDiff(@Nullable AjaxRequestTarget target, WebMarkupContainer container) {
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
		
		comparison = getPullRequest().getUpdateComparison(state.sinceUpdateNumber, state.untilUpdateNumber);
		Component revisionDiff = new RevisionDiffPanel("revisionDiff", comparison.base().commit().name(),
				comparison.newCommitHash(), state.blobPath, state.mark, pathFilterModel, whitespaceOptionModel,
				blameModel, this) {
			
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
			@Nullable
			protected String getMarkUrl(String blobPath, DiffPlanarRange mark) {
				if (mark.isLeftSide() && comparison.base().synthetic())
					return null;
				State markState = new State();
				markState.blobPath = blobPath;
				markState.mark = mark;
				markState.blame = state.blame;
				markState.sinceUpdateNumber = state.sinceUpdateNumber;
				markState.untilUpdateNumber = state.untilUpdateNumber;
				markState.pathFilter = state.pathFilter;
				markState.whitespaceOption = state.whitespaceOption;
				return urlFor(PullRequestChangesPage.class, paramsOf(getPullRequest(), markState)).toString();
			}

			@Override
			protected String getCommentOldCommitHash() {
				return comparison.oldCommitHash();
			}

			@Override
			protected Project getProject() {
				return projectModel.getObject();
			}

			@Override
			protected PullRequest getPullRequest() {
				return requestModel.getObject();
			}

			@Override
			protected Component newToolbarExtension(String id) {
				var fragment = new Fragment(id, "toolbarExtensionFrag", PullRequestChangesPage.this);
				fragment.add(newPublishDraftsLink("publishDrafts", true));
				return fragment;
			}

			@Override
			protected RevisionDiffReviewSupport getReviewSupport() {
				if (getLoginUser() != null) {
					return new RevisionDiffReviewSupport() {

						@Override
						public void setReviewed(String blobPath, boolean reviewed) {
							var reviewedFiles = reviewedFilesModel.getObject();
							var reviewedFile = reviewedFiles.get(blobPath);
							if (reviewed) {
								if (reviewedFile == null) {
									reviewedFile = new ReviewedFile();
									reviewedFile.setUser(getLoginUser());
									reviewedFile.setCommitHash(comparison.newCommitHash());
									reviewedFile.setBlobPath(blobPath);
								}
								reviewedFile.setDate(new Date());
								reviewedFileService.createOrUpdate(reviewedFile);
								reviewedFiles.put(blobPath, reviewedFile);
							} else if (reviewedFile != null) {
								reviewedFileService.delete(reviewedFile);
								reviewedFiles.remove(blobPath);
							}
						}

						@Override
						public boolean isReviewed(String blobPath) {
							return reviewedFilesModel.getObject().containsKey(blobPath);
						}

					};
				} else {
					return null;
				}
			}

		};
		
		revisionDiff.setOutputMarkupId(true);
		
		if (target != null) {
			container.replace(revisionDiff);
			target.add(revisionDiff);
		} else {
			container.add(revisionDiff);
		}
	}
	
	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(JavaScriptHeaderItem.forReference(new PullRequestChangesResourceReference()));
	}

	@Override
	protected Collection<String> getCssClasses() {
		var cssClasses = super.getCssClasses();
		cssClasses.add("hide-side-info");
		return cssClasses;
	}

	@Override
	public CodeComment getOpenComment() {
		if (state.commentId != null)
			return OneDev.getInstance(CodeCommentService.class).load(getProject(), state.commentId);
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
	
	public State getState() {
		return state;
	}

	@Override
	public void onAddComment(AjaxRequestTarget target) {
		state.commentId = null;
		state.mark = null;
		pushState(target);
	}

	@Override
	public PageParameters getParamsBeforeEdit() {
		return paramsOf(getPullRequest(), state);
	}

	@Override
	public PageParameters getParamsAfterEdit() {
		PageParameters params = getParamsBeforeEdit();
		params.set(PARAM_SINCE_UPDATE, state.untilUpdateNumber);
		params.remove(PARAM_UNTIL_UPDATE);
		params.remove(PARAM_PATH);
		params.remove(PARAM_MARK);
		return params;
	}
	
	public static class State implements Serializable {

		@Serial
		private static final long serialVersionUID = 1L;
		
		/** Exclusive starting update number. Zero represents the PR comparison base. */
		public int sinceUpdateNumber;

		/** Inclusive ending update number. */
		public int untilUpdateNumber;

		@Nullable
		public String blobPath;

		public boolean blame;

		@Nullable
		public String createdCommitHash;

		@Nullable
		public WhitespaceOption whitespaceOption;
		
		@Nullable
		public String pathFilter;
		
		@Nullable
		public Long commentId;
		
		@Nullable
		public DiffPlanarRange mark;

		void readUpdates(PullRequest request, PageParameters params, @Nullable CodeComment comment) {
			var sinceParam = params.get(PARAM_SINCE_UPDATE).toString();
			var untilParam = params.get(PARAM_UNTIL_UPDATE).toString();
			createdCommitHash = untilParam == null ? params.get(ProjectBlobPage.PARAM_CREATED_COMMIT).toString() : null;
			if (sinceParam == null && untilParam == null && createdCommitHash == null && comment != null
					&& request.equals(comment.getCompareContext().getPullRequest())) {
				setCommentUpdates(comment);
				return;
			}
			try {
				sinceUpdateNumber = sinceParam != null ? Integer.parseInt(sinceParam) : 0;
				if (createdCommitHash != null) {
					untilUpdateNumber = request.getUpdateNumber(createdCommitHash);
					if (untilUpdateNumber != 0)
						createdCommitHash = null;
				} else {
					untilUpdateNumber = untilParam != null ? Integer.parseInt(untilParam) : request.getUpdates().size();
				}
			} catch (NumberFormatException e) {
				throw new ExplicitException("Invalid pull request update number");
			}
		}

		private void setCommentUpdates(CodeComment comment) {
			var context = comment.getCompareContext();
			var range = context.getPullRequest().getUpdateRange(context.getOldCommitHash(), context.getNewCommitHash());
			sinceUpdateNumber = range.sinceUpdate();
			untilUpdateNumber = range.untilUpdate();
		}
	}

	@Override
	public Map<CodeComment, PlanarRange> getOldComments(String blobPath) {
		Map<CodeComment, PlanarRange> oldComments = new HashMap<>();
		for (Map.Entry<CodeComment, PlanarRange> entry: oldCommentsModel.getObject().entrySet()) {
			if (entry.getKey().getMark().getPath().equals(blobPath))
				oldComments.put(entry.getKey(), entry.getValue());
		}
		return oldComments;
	}

	@Override
	public Map<CodeComment, PlanarRange> getNewComments(String blobPath) {
		Map<CodeComment, PlanarRange> newComments = new HashMap<>();
		for (Map.Entry<CodeComment, PlanarRange> entry: newCommentsModel.getObject().entrySet()) {
			if (entry.getKey().getMark().getPath().equals(blobPath))
				newComments.put(entry.getKey(), entry.getValue());
		}
		return newComments;
	}

	@Override
	public Collection<CodeProblem> getOldProblems(String blobPath) {
		Set<CodeProblem> problems = new HashSet<>();
		ObjectId buildCommitId = comparison.base().commit();
		for (Build build: getProject().getBuilds(buildCommitId))
			problems.addAll(ProblemReport.getCodeProblems(build, blobPath, null));
		return problems;
	}

	@Override
	public Collection<CodeProblem> getNewProblems(String blobPath) {
		Set<CodeProblem> problems = new HashSet<>();
		PullRequest request = getPullRequest();
		if (request.getBuildCommitHash() != null) {
			var buildCommitId = ObjectId.fromString(request.getBuildCommitHash());
			for (Build build: getProject().getBuilds(buildCommitId)) {
				if (request.equals(build.getRequest())) {
					for (CodeProblem problem: ProblemReport.getCodeProblems(build, blobPath, null)) {
						if (!comparison.newCommitHash().equals(buildCommitId.name())) {
							Map<Integer, Integer> lineMapping = getLineMapping(buildCommitId,
									ObjectId.fromString(comparison.newCommitHash()), blobPath);
							if (problem.getTarget() instanceof BlobTarget) {
								BlobTarget repoTarget = (BlobTarget) problem.getTarget();
								if (repoTarget.getLocation() != null) {
									PlanarRange location = DiffUtils.mapRange(lineMapping, repoTarget.getLocation());
									if (location != null) {
										repoTarget = new BlobTarget(repoTarget.getGroupKey().getName(), location);
										problems.add(new CodeProblem(problem.getSeverity(), repoTarget, problem.getMessage()));
									}
								}
							}
						} else {
							problems.add(problem);
						}
					}
				}
			}
		}
		return problems;
	}

	@Override
	public Map<Integer, CoverageStatus> getOldCoverages(String blobPath) {
		Map<Integer, CoverageStatus> coverages = new HashMap<>();
		ObjectId buildCommitId = comparison.base().commit();
		for (Build build: getProject().getBuilds(buildCommitId))
			coverages.putAll(CoverageStats.getLineCoverages(build, blobPath, null));
		return coverages;
	}

	@Override
	public Map<Integer, CoverageStatus> getNewCoverages(String blobPath) {
		Map<Integer, CoverageStatus> coverages = new HashMap<>();
		PullRequest request = getPullRequest();
		if (request.getBuildCommitHash() != null) {
			var buildCommitId = ObjectId.fromString(request.getBuildCommitHash());
			for (Build build: getProject().getBuilds(buildCommitId)) {
				if (request.equals(build.getRequest())) {
					for (Map.Entry<Integer, CoverageStatus> entry: CoverageStats.getLineCoverages(build, blobPath, null).entrySet()) {
						if (!comparison.newCommitHash().equals(buildCommitId.name())) {
							Map<Integer, Integer> lineMapping = getLineMapping(buildCommitId,
									ObjectId.fromString(comparison.newCommitHash()), blobPath);
							Integer mappedLine = lineMapping.get(entry.getKey());
							if (mappedLine != null)
								coverages.put(mappedLine, entry.getValue());
						} else {
							coverages.put(entry.getKey(), entry.getValue());
						}
					}
				}
			}
		}

		return coverages;
	}

	@Override
	public List<ChatTool> getChatTools() {
		var tools = new ArrayList<ChatTool>();
		var projectId = getProject().getId();
		var requestId = getPullRequest().getId();
		if (comparison != null) {
			var oldCommitId = comparison.base().commit();
			var newCommitId = ObjectId.fromString(comparison.newCommitHash());
			tools.addAll(wrapForChat(getDiffTools(projectId, oldCommitId, newCommitId, requestId)));
		}
		tools.addAll(super.getChatTools());
		return tools;
	}
	
}
