package io.onedev.server.web.page.project.pullrequests.detail;

import static io.onedev.server.ai.ToolUtils.wrapForChat;
import static io.onedev.server.entityreference.ReferenceUtils.transformReferences;
import static io.onedev.server.model.PullRequestReview.Status.PENDING;
import static io.onedev.server.model.support.pullrequest.MergeStrategy.CREATE_MERGE_COMMIT_IF_NECESSARY;
import static io.onedev.server.web.translation.Translation._T;
import static org.unbescape.html.HtmlEscape.escapeHtml5;

import java.io.Serializable;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.commons.lang3.StringUtils;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.wicket.Component;
import org.apache.wicket.Page;
import org.apache.wicket.RestartResponseException;
import org.apache.wicket.Session;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.attributes.AjaxRequestAttributes;
import org.apache.wicket.ajax.form.AjaxFormComponentUpdatingBehavior;
import org.apache.wicket.ajax.form.OnChangeAjaxBehavior;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.ajax.markup.html.form.AjaxButton;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.core.request.handler.IPartialPageRequestHandler;
import org.apache.wicket.event.IEvent;
import org.apache.wicket.markup.ComponentTag;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.head.JavaScriptHeaderItem;
import org.apache.wicket.markup.head.OnDomReadyHeaderItem;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.CheckBox;
import org.apache.wicket.markup.html.form.DropDownChoice;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.html.form.IChoiceRenderer;
import org.apache.wicket.markup.html.form.TextField;
import org.apache.wicket.markup.html.link.BookmarkablePageLink;
import org.apache.wicket.markup.html.link.Link;
import org.apache.wicket.markup.html.list.ListItem;
import org.apache.wicket.markup.html.list.ListView;
import org.apache.wicket.markup.html.panel.Fragment;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.LoadableDetachableModel;
import org.apache.wicket.model.Model;
import org.apache.wicket.model.PropertyModel;
import org.apache.wicket.request.cycle.IRequestCycleListener;
import org.apache.wicket.request.cycle.RequestCycle;
import org.apache.wicket.request.flow.RedirectToUrlException;
import org.apache.wicket.request.mapper.parameter.PageParameters;
import org.eclipse.jgit.lib.ObjectId;
import org.jetbrains.annotations.Nullable;

import com.google.common.collect.Sets;

import io.onedev.server.ai.ChatTool;
import io.onedev.server.ai.ToolUtils;
import io.onedev.server.ai.tools.pullrequest.GetPullRequest;
import io.onedev.server.ai.tools.pullrequest.GetPullRequestComments;
import io.onedev.server.attachment.AttachmentSupport;
import io.onedev.server.attachment.ProjectAttachmentSupport;
import io.onedev.server.data.migration.VersionedXmlDoc;
import io.onedev.server.entityreference.EntityReference;
import io.onedev.server.entityreference.LinkTransformer;
import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.git.GitUtils;
import io.onedev.server.git.PullRequestMergeResult;
import io.onedev.server.git.service.GitService;
import io.onedev.server.git.service.RefFacade;
import io.onedev.server.model.AbstractEntity;
import io.onedev.server.model.Build;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestAssignment;
import io.onedev.server.model.PullRequestLabel;
import io.onedev.server.model.PullRequestReview;
import io.onedev.server.model.PullRequestReview.Status;
import io.onedev.server.model.PullRequestWatch;
import io.onedev.server.model.User;
import io.onedev.server.model.Workspace;
import io.onedev.server.model.support.CommentRevision;
import io.onedev.server.model.support.EntityReaction;
import io.onedev.server.model.support.EntityWatch;
import io.onedev.server.model.support.code.BuildRequirement;
import io.onedev.server.model.support.pullrequest.MergePreview;
import io.onedev.server.model.support.pullrequest.MergeStrategy;
import io.onedev.server.model.support.pullrequest.PullRequestStack;
import io.onedev.server.search.entity.EntityQuery;
import io.onedev.server.search.entity.pullrequest.PullRequestQuery;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.security.permission.ProjectPermission;
import io.onedev.server.security.permission.ReadCode;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.PullRequestAssignmentService;
import io.onedev.server.service.PullRequestChangeService;
import io.onedev.server.service.PullRequestLabelService;
import io.onedev.server.service.PullRequestReactionService;
import io.onedev.server.service.PullRequestReviewService;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.service.PullRequestWatchService;
import io.onedev.server.service.UserService;
import io.onedev.server.util.DateUtils;
import io.onedev.server.util.ProjectAndRevision;
import io.onedev.server.util.ProjectScope;
import io.onedev.server.util.ProjectScopedBranch;
import io.onedev.server.web.WebSession;
import io.onedev.server.web.ajaxlistener.ConfirmClickListener;
import io.onedev.server.web.asset.emoji.Emojis;
import io.onedev.server.web.behavior.ChangeObserver;
import io.onedev.server.web.behavior.ReferenceInputBehavior;
import io.onedev.server.web.component.MultilineLabel;
import io.onedev.server.web.component.beaneditmodal.BeanEditModalPanel;
import io.onedev.server.web.component.branch.BranchLink;
import io.onedev.server.web.component.codecomment.CodeCommentDraftsChanged;
import io.onedev.server.web.component.comment.CommentHistoryLink;
import io.onedev.server.web.component.comment.CommentPanel;
import io.onedev.server.web.component.comment.ReactionSupport;
import io.onedev.server.web.component.entity.labels.EntityLabelsPanel;
import io.onedev.server.web.component.entity.nav.EntityNavPanel;
import io.onedev.server.web.component.entity.reference.EntityReferencePanel;
import io.onedev.server.web.component.entity.watches.EntityWatchesPanel;
import io.onedev.server.web.component.floating.AlignPlacement;
import io.onedev.server.web.component.floating.FloatingPanel;
import io.onedev.server.web.component.icontitle.IconTitle;
import io.onedev.server.web.component.job.RunJobLink;
import io.onedev.server.web.component.link.DropdownLink;
import io.onedev.server.web.component.link.ViewStateAwarePageLink;
import io.onedev.server.web.component.markdown.ContentVersionSupport;
import io.onedev.server.web.component.menu.MenuItem;
import io.onedev.server.web.component.menu.MenuLink;
import io.onedev.server.web.component.modal.ModalLink;
import io.onedev.server.web.component.modal.ModalPanel;
import io.onedev.server.web.component.modal.confirm.ConfirmModalPanel;
import io.onedev.server.web.component.project.gitprotocol.GitProtocolPanel;
import io.onedev.server.web.component.pullrequest.assignment.AssignmentListPanel;
import io.onedev.server.web.component.pullrequest.build.PullRequestJobsPanel;
import io.onedev.server.web.component.pullrequest.review.ReviewListPanel;
import io.onedev.server.web.component.sideinfo.SideInfoLink;
import io.onedev.server.web.component.sideinfo.SideInfoPanel;
import io.onedev.server.web.component.svg.SpriteImage;
import io.onedev.server.web.component.tabbable.PageTab;
import io.onedev.server.web.component.tabbable.PageTabHead;
import io.onedev.server.web.component.tabbable.Tab;
import io.onedev.server.web.component.tabbable.Tabbable;
import io.onedev.server.web.component.user.ident.Mode;
import io.onedev.server.web.component.user.ident.UserIdentPanel;
import io.onedev.server.web.component.workspace.speclist.WorkspaceSpecListPanel;
import io.onedev.server.web.editable.InplacePropertyEditLink;
import io.onedev.server.web.page.base.BasePage;
import io.onedev.server.web.page.project.ProjectPage;
import io.onedev.server.web.page.project.commits.CommitDetailPage;
import io.onedev.server.web.page.project.compare.RevisionComparePage;
import io.onedev.server.web.page.project.overview.ProjectOverviewPage;
import io.onedev.server.web.page.project.pullrequests.InvalidPullRequestPage;
import io.onedev.server.web.page.project.pullrequests.ProjectPullRequestsPage;
import io.onedev.server.web.page.project.pullrequests.create.NewPullRequestPage;
import io.onedev.server.web.page.project.pullrequests.detail.activities.PullRequestActivitiesPage;
import io.onedev.server.web.page.project.pullrequests.detail.changes.PullRequestChangesPage;
import io.onedev.server.web.page.project.pullrequests.detail.codecomments.PullRequestCodeCommentsPage;
import io.onedev.server.web.page.project.pullrequests.detail.operationdlg.CommentableOperationPanel;
import io.onedev.server.web.page.project.pullrequests.detail.operationdlg.ManualMergePanel;
import io.onedev.server.web.page.project.pullrequests.detail.operationdlg.MergeOptionsPanel;
import io.onedev.server.web.page.project.pullrequests.detail.operationdlg.PublishDraftsPanel;
import io.onedev.server.web.util.ConfirmClickModifier;
import io.onedev.server.web.util.Cursor;
import io.onedev.server.web.util.CursorSupport;
import io.onedev.server.web.util.DeleteCallback;
import io.onedev.server.web.util.PullRequestAware;
import io.onedev.server.web.util.TextUtils;
import io.onedev.server.web.util.editbean.CommitMessageBean;
import io.onedev.server.web.util.editbean.LabelsBean;
import io.onedev.server.workspace.WorkspaceService;
import io.onedev.server.xodus.VisitInfoService;
import jakarta.inject.Inject;
import jakarta.persistence.EntityNotFoundException;

public abstract class PullRequestDetailPage extends ProjectPage implements PullRequestAware {

	public static final String PARAM_REQUEST = "request";

	private static final String KEY_SCROLL_TOP = "onedev.pullRequest.scrollTop";

	private enum MergeOutcome {
		FAST_FORWARDED("fastForwarded"),
		MERGED("merged"),
		MERGED_OUTSIDE("mergedOutside"),
		SQUASHED("squashed"),
		REBASED("rebased");

		private final String componentId;

		MergeOutcome(String componentId) {
			this.componentId = componentId;
		}
	}

	private static @Nullable MergeOutcome getMergeOutcome(PullRequest request) {
		if (!request.isMerged())
			return null;
		var preview = request.getMergePreview();
		if (preview == null)
			return MergeOutcome.MERGED_OUTSIDE;
		if (preview.getHeadCommitHash().equals(preview.getMergeCommitHash()))
			return MergeOutcome.FAST_FORWARDED;
		return switch (preview.getMergeStrategy()) {
			case CREATE_MERGE_COMMIT, CREATE_MERGE_COMMIT_IF_NECESSARY -> MergeOutcome.MERGED;
			case SQUASH_SOURCE_BRANCH_COMMITS -> MergeOutcome.SQUASHED;
			case REBASE_SOURCE_BRANCH_COMMITS -> MergeOutcome.REBASED;
		};
	}

	private static @Nullable String getResolutionAdvice(PullRequestMergeResult.Failure failure) {
		return switch (failure.cause()) {
			case MERGE_CONFLICT, REPLAY_CONFLICT -> null; // These have a Git command walkthrough.
			case UNRELATED -> _T("Check the target branch. If it is correct, create a branch from that target, cherry-pick the intended commits onto it, and open a pull request from the new branch.");
			case BASE_CONFLICT -> _T("Rebuild the source branch from the current target, reapplying the intended changes as new commits. Review the diff against the target, then push the rebuilt source branch with --force-with-lease.");
			case ORIGINAL_MERGE_CONFLICT -> _T("Inspect the original merge and reapply its manual resolutions while rebasing onto the target. Verify those edits before pushing the rebased source branch.");
			case UNSUPPORTED_MERGE -> _T("Choose a merge or squash strategy, or rebuild the source branch on the target using single-parent commits. Check that the rewritten branch includes the intended changes from the multi-parent merge before pushing.");
			case VERIFICATION_CONFLICT -> _T("Merge the target into a temporary copy of the source branch and resolve any conflicts. Use that result to check and correct the manually rebased source branch before pushing it.");
			case VERIFICATION_MISMATCH -> _T("Compare the affected files after the manual rebase with the intended changes from both branches. Restore missing merge resolutions and correct unintended changes before pushing the source branch.");
		};
	}

	protected final IModel<PullRequest> requestModel;

	private final IModel<PullRequestStack> stackModel = new LoadableDetachableModel<>() {
		@Override
		protected PullRequestStack load() {
			return pullRequestService.getStack(getPullRequest());
		}
	};

	private final IModel<PullRequest> blockingAncestorModel = new LoadableDetachableModel<>() {
		@Override
		protected PullRequest load() {
			return getPullRequest().getBlockingAncestor();
		}
	};

	private final IModel<MergePreview> mergePreviewModel = new LoadableDetachableModel<>() {
		@Override
		protected MergePreview load() {
			return getPullRequest().getCurrentMergePreview();
		}
	};

	private final IModel<Long> draftCountModel = new LoadableDetachableModel<>() {
		@Override
		protected Long load() {
			return canOperateOnPullRequest()
					? codeCommentService.countDrafts(getPullRequest(), SecurityUtils.getAuthUser()) : 0L;
		}
	};

	private boolean isEditingTitle;

	private String title;

	private Long latestUpdateId;

	private MergeStrategy mergeStrategy;

	@Inject
	private PullRequestService pullRequestService;

	@Inject
	private UserService userService;

	@Inject
	private GitService gitService;

	@Inject
	private CodeCommentService codeCommentService;

	@Inject
	private PullRequestReviewService pullRequestReviewService;

	@Inject
	private PullRequestChangeService pullRequestChangeService;

	@Inject
	private PullRequestAssignmentService pullRequestAssignmentService;

	@Inject
	private PullRequestLabelService pullRequestLabelService;

	@Inject
	private PullRequestWatchService pullRequestWatchService;

	@Inject
	private PullRequestReactionService pullRequestReactionService;

	@Inject
	private WorkspaceService workspaceService;

	@Inject
	private VisitInfoService visitInfoService;	

	@Inject
	private Set<PullRequestSummaryContribution> summaryContributions;

	public PullRequestDetailPage(PageParameters params) {
		super(params);

		String requestNumberString = params.get(PARAM_REQUEST).toString();
		if (StringUtils.isBlank(requestNumberString)) {
			throw new RestartResponseException(ProjectPullRequestsPage.class,
					ProjectPullRequestsPage.paramsOf(getProject(), null, 0));
		}

		requestModel = new LoadableDetachableModel<>() {

			@Override
			protected PullRequest load() {
				Long requestNumber;
				try {
					requestNumber = Long.valueOf(requestNumberString);
				} catch (NumberFormatException e) {
					throw new NotAcceptableException(MessageFormat.format(_T("Invalid pull request number: {0}"), requestNumberString));
				}

				PullRequest request = pullRequestService.find(getProject(), requestNumber);
				if (request == null) {
					throw new EntityNotFoundException(MessageFormat.format(_T("Unable to find pull request #{0} in project {1}"), requestNumber, getProject().getPath()));
				} else if (!request.getTargetProject().equals(getProject())) {
					throw new RestartResponseException(getPageClass(), paramsOf(request));
				} else {
					return request;
				}
			}

		};

		if (getPullRequest().isCommitsMissing() || getPullRequest().getComparisonBase(false) == null) {
			throw new RestartResponseException(InvalidPullRequestPage.class,
					InvalidPullRequestPage.paramsOf(getPullRequest()));
		}

		latestUpdateId = requestModel.getObject().getLatestUpdate().getId();
	}

	private WebMarkupContainer newRequestHead() {
		WebMarkupContainer requestHead = new WebMarkupContainer("requestHeader");
		requestHead.setOutputMarkupId(true);
		add(requestHead);

		requestHead.add(new Label("title", new LoadableDetachableModel<String>() {

			@Override
			protected String load() {
				PullRequest request = getPullRequest();
				var transformed = transformReferences(request.getTitle(), request.getTargetProject(),
						new LinkTransformer(null));
				return Emojis.getInstance().apply(transformed);				
			}

		}) {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(!isEditingTitle);
			}

		}.setEscapeModelStrings(false));

		requestHead.add(new WebMarkupContainer("workInProgress") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(getPullRequest().isWorkInProgress());
			}

		}.setOutputMarkupPlaceholderTag(true).add(new ChangeObserver() {

			@Override
			public Collection<String> findObservables() {
				return Sets.newHashSet(PullRequest.getChangeObservable(getPullRequest().getId()));
			}

		}));
		requestHead.add(new Label("number", "#" + getPullRequest().getNumber()));

		requestHead.add(new AjaxLink<Void>("edit") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				isEditingTitle = true;

				target.add(requestHead);
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();

				setVisible(!isEditingTitle && SecurityUtils.canModifyPullRequest(getPullRequest()));
			}

		});

		Form<?> form = new Form<Void>("editForm") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(isEditingTitle);
			}

		};
		form.add(AttributeAppender.append("class", new LoadableDetachableModel<String>() {

			@Override
			protected String load() {
				if (form.hasError())
					return "is-invalid";
				else
					return "";
			}

		}));
		requestHead.add(form);

		title = getPullRequest().getTitle();
		form.add(new TextField<>("title", new IModel<String>() {

			@Override
			public void detach() {
			}

			@Override
			public String getObject() {
				return title;
			}

			@Override
			public void setObject(String object) {
				title = object;
			}

		}).setRequired(true).add(new ReferenceInputBehavior() {

			@Override
			protected Project getProject() {
				return PullRequestDetailPage.this.getProject();
			}

		}));

		form.add(new AjaxButton("save") {

			@Override
			protected void onSubmit(AjaxRequestTarget target) {
				super.onSubmit(target);

				var user = SecurityUtils.getUser();
				pullRequestChangeService.changeTitle(user, getPullRequest(), title);
				notifyPullRequestChange(target);
				isEditingTitle = false;

				target.add(requestHead);
				resizeWindow(target);
			}

			@Override
			protected void onError(AjaxRequestTarget target) {
				super.onError(target);
				target.add(requestHead);
			}

		});

		form.add(new AjaxLink<Void>("cancel") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				isEditingTitle = false;
				target.add(requestHead);
				resizeWindow(target);
			}

		});

		requestHead.add(new DropdownLink("stackHint", new AlignPlacement(100, 100, 100, 0, 6)) {
			@Override
			protected Component newContent(String id, FloatingPanel dropdown) {
				var fragment = new Fragment(id, "stackHintFrag", PullRequestDetailPage.this);
				fragment.add(new IconTitle("title", "stack", _T("Stacked Pull Requests")));
				return fragment;
			}
		}.setVisible(false));
		requestHead.add(new SideInfoLink("moreInfo"));

		return requestHead;
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();

		add(newRequestHead());
		add(newStatusBarContainer());
		add(newDescriptionContainer());

		WebMarkupContainer summaryContainer = new WebMarkupContainer("requestSummary") {

			@Override
			public void renderHead(IHeaderResponse response) {
				super.renderHead(response);
				response.render(OnDomReadyHeaderItem.forScript("onedev.server.pullRequestDetail.onSummaryDomReady();"));
			}

		};

		summaryContainer.add(newDraftsObserver());
		summaryContainer.setOutputMarkupId(true);
		add(summaryContainer);
		summaryContainer.add(newDraftsNotice());
		summaryContainer.add(newBlockingAncestor());

		summaryContainer.add(new Label("reconciliationError", new IModel<String>() {

			@Override
			public String getObject() {
				return getPullRequest().getReconciliationError();
			}

		}) {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(getPullRequest().getReconciliationError() != null);
			}

		});

		summaryContainer.add(new WebMarkupContainer("discarded") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(getPullRequest().isDiscarded());
			}

		});

		for (var outcome : MergeOutcome.values()) {
			summaryContainer.add(new WebMarkupContainer(outcome.componentId) {
				@Override
				protected void onConfigure() {
					super.onConfigure();
					setVisible(getMergeOutcome(getPullRequest()) == outcome);
				}
			});
		}

		summaryContainer.add(new WebMarkupContainer("calculatingMergePreview") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(getPullRequest().isOpen() && mergePreviewModel.getObject() == null
						&& blockingAncestorModel.getObject() == null);
			}

		});
		summaryContainer.add(new WebMarkupContainer("sourceBranchOutdated") {

			@Override
			protected void onInitialize() {
				super.onInitialize();
				add(new Link<Void>("detail") {

					@Override
					public void onClick() {
						previewSourceUpdate();
					}

				});
				add(newUpdateSourceBranchLink());
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(getPullRequest().isOpen()
						&& getPullRequest().getSourceHead() != null
						&& getPullRequest().isSourceOutdated());
			}
		});

		summaryContainer.add(new WebMarkupContainer("hasMergeConflict") {

			@Override
			protected void onInitialize() {
				super.onInitialize();

				var failureModel = mergePreviewModel.map(MergePreview::getFailure);
				add(new Label("failure", () -> {
					var failure = failureModel.getObject();
					if (failure == null || failure.cause() == PullRequestMergeResult.Cause.MERGE_CONFLICT)
						return _T("There are merge conflicts");
					return failure.describeCause();
				}));
				var affectedFiles = new WebMarkupContainer("affectedFiles") {
					@Override
					protected void onConfigure() {
						super.onConfigure();
						var failure = failureModel.getObject();
						setVisible(failure != null && failure.fileCount() != 0);
					}
				};
				affectedFiles.add(new Label("count", failureModel.map(failure ->
						MessageFormat.format(_T("Affected files ({0})"), failure.fileCount()))));
				affectedFiles.add(new ListView<String>("paths", failureModel.map(failure -> failure.paths())) {
					@Override
					protected void populateItem(ListItem<String> item) {
						item.add(new Label("path", item.getModel()));
					}
				});
				add(affectedFiles);

				var adviceModel = failureModel.map(PullRequestDetailPage::getResolutionAdvice);
				add(new Label("resolutionAdvice", adviceModel) {
					@Override
					protected void onConfigure() {
						super.onConfigure();
						setVisible(getPullRequest().getSource() != null && getDefaultModelObject() != null);
					}
				});
				add(new DropdownLink("resolveInstructions", AlignPlacement.bottom(6)) {

					@Override
					protected void onInitialize(FloatingPanel dropdown) {
						dropdown.add(AttributeAppender.append("class", "conflict-resolve-instruction"));
					}

					@Override
					protected void onConfigure() {
						super.onConfigure();
						setVisible(getPullRequest().getSource() != null && adviceModel.getObject() == null);
					}

					@Override
					protected Component newContent(String id, FloatingPanel dropdown) {
						if (getPullRequest().getTargetProject().equals(getPullRequest().getSourceProject())) {
							return new ConflictResolveInstructionsPanel(id) {

								@Override
								protected PullRequest getPullRequest() {
									return PullRequestDetailPage.this.getPullRequest();
								}

							};
						} else {
							return new GitProtocolPanel(id) {

								@Override
								protected Component newContent(String componentId) {
									return new ConflictResolveInstructionsPanel(componentId) {

										@Override
										protected PullRequest getPullRequest() {
											return PullRequestDetailPage.this.getPullRequest();
										}

									};
								}

								@Override
								protected Project getProject() {
									return getPullRequest().getTargetProject();
								}

							};
						}
					}

				});
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				var preview = mergePreviewModel.getObject();
				setVisible(getPullRequest().isOpen()
						&& preview != null
						&& preview.getMergeCommitHash() == null);
			}

		});
		summaryContainer.add(new WebMarkupContainer("calculatedMergePreview") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				var preview = mergePreviewModel.getObject();
				setVisible(getPullRequest().isOpen()
						&& preview != null
						&& preview.getMergeCommitHash() != null);
			}

		});

		summaryContainer.add(new WebMarkupContainer("noValidCommitSignature") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(getPullRequest().isOpen() && !getPullRequest().isSignatureRequirementSatisfied());
			}

		});
		summaryContainer.add(new WebMarkupContainer("workInProgress") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(getPullRequest().isOpen() && getPullRequest().isWorkInProgress());
			}

		});
		summaryContainer.add(new WebMarkupContainer("requestedForChanges") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(getPullRequest().isOpen() && requestedForChanges());
			}

		});
		summaryContainer.add(new WebMarkupContainer("waitingForReviews") {

			@Override
			protected void onConfigure() {
				super.onConfigure();

				setVisible(getPullRequest().isOpen() && !requestedForChanges()
						&& getPullRequest().getReviews().stream().anyMatch(it-> it.getStatus()==Status.PENDING));
			}

		});
		summaryContainer.add(new WebMarkupContainer("unsuccessfulBuilds") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				PullRequest request = getPullRequest();
				setVisible(request.isOpen() && request.getCurrentBuilds().stream().anyMatch(build ->
						build.isFinished() && !build.isSuccessful()
								&& request.getBuildRequirement().getRequiredJobs().contains(build.getJobName())));
			}

		});
		summaryContainer.add(new WebMarkupContainer("unfinishedBuilds") {

			@Override
			protected void onConfigure() {
				super.onConfigure();

				PullRequest request = getPullRequest();
				setVisible(request.isOpen() && request.getCurrentBuilds().stream().anyMatch(build ->
						!build.isFinished() && request.getBuildRequirement().getRequiredJobs().contains(build.getJobName())));
			}

		});

		summaryContainer.add(new Label("commitMessageCheckError", new LoadableDetachableModel<>() {
			@Override
			protected String load() {
				var commitMessageError = getPullRequest().checkCommitMessages();
				if (commitMessageError != null) {
					if (commitMessageError.getCommitId() != null) {
						var params = CommitDetailPage.paramsOf(getProject(), commitMessageError.getCommitId().name());
						return MessageFormat.format(_T("Error validating commit message of <a href=\"{0}\" class='text-monospace font-size-sm'>{1}</a>: {2}"),
								RequestCycle.get().urlFor(CommitDetailPage.class, params),
								GitUtils.abbreviateSHA(commitMessageError.getCommitId().name()),
								escapeHtml5(commitMessageError.getErrorMessage()));
					} else {
						return MessageFormat.format(_T("Error validating auto merge commit message: {0}"),
								escapeHtml5(commitMessageError.getErrorMessage()));
					}
				} else {
					return null;
				}
			}
		}) {
			@Override
			protected void onConfigure() {
				super.onConfigure();
				PullRequest request = getPullRequest();
				if (request.isOpen())
					setVisible(getDefaultModelObject() != null);
				else
					setVisible(false);
			}
		}.setEscapeModelStrings(false));

		summaryContainer.add(new Label("fileTypesCheckError", new LoadableDetachableModel<>() {			
			@Override
			protected String load() {
				var violatedFileTypes = getPullRequest().getViolatedFileTypes();
				if (violatedFileTypes.isEmpty())
					return null;
				else
					return MessageFormat.format(_T("The change contains disallowed file type(s): {0}"), StringUtils.join(violatedFileTypes, ", "));
			}
		}) {
			@Override
			protected void onConfigure() {
				super.onConfigure();
				PullRequest request = getPullRequest();
				if (request.isOpen())
					setVisible(getDefaultModelObject() != null);
				else
					setVisible(false);
			}
		}.setEscapeModelStrings(false));

		summaryContainer.add(new Label("requiredJobsMessage", new IModel<String>() {
			@Override
			public String getObject() {
				if (getPullRequest().getBuildRequirement().isStrictMode())
					return _T("Jobs required to be successful on merge commit: ");
				else
					return _T("Jobs required to be successful: ");
			}
		}));
		summaryContainer.add(new ListView<String>("requiredJobs", new LoadableDetachableModel<List<String>>() {
			@Override
			protected List<String> load() {
				PullRequest request = getPullRequest();
				BuildRequirement buildRequirement = request.getBuildRequirement();
				List<String> requiredJobs = new ArrayList<>(buildRequirement.getRequiredJobs());
				for (Build build: request.getCurrentBuilds())
					requiredJobs.remove(build.getJobName());
				return requiredJobs;
			}

		}) {

			@Override
			protected void populateItem(ListItem<String> item) {
				String jobName = item.getModelObject();
				item.add(new Label("jobName", jobName));

				PullRequest request = getPullRequest();
				var commitId = ObjectId.fromString(request.getBuildCommitHash());
				var contributingBranches = request.getContributingBranchesForCommit(commitId);
				var buildSpec = getProject().getBuildSpec(commitId);
				item.add(new RunJobLink("runJob", commitId, jobName, request.getBuildRef()) {

					@Override
					protected Project getProject() {
						return PullRequestDetailPage.this.getProject();
					}

					@Nullable
					@Override
					protected PullRequest getPullRequest() {
						return PullRequestDetailPage.this.getPullRequest();
					}

					@Override
					protected @Nullable Set<ProjectScopedBranch> getContributingBranches(@Nullable PullRequest request) {
						return contributingBranches;
					}

					@Override
					protected void onConfigure() {
						super.onConfigure();
						setVisible(buildSpec != null 
								&& buildSpec.getJobMap().containsKey(jobName) 
								&& (SecurityUtils.canRunJob(getProject(), jobName) || SecurityUtils.canModifyPullRequest(getPullRequest())));
					}

					@Override
					protected ObjectId getSeenBranchTip(String branch) {
						return null;
					}

				});	
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();

				setVisible(getPullRequest().isOpen()
						&& getPullRequest().getBuildCommitHash() != null
						&& !getModelObject().isEmpty());
			}

		});

		summaryContainer.add(new WebMarkupContainer("mergeableByCodeWriters") {

			@Override
			protected void onConfigure() {
				super.onConfigure();

				setVisible(!SecurityUtils.canWriteCode(getProject()) && isReadyToMerge());
			}

		});

		summaryContainer.add(newSummaryContributions());

		add(newOperationsContainer());
		add(newMoreInfoContainer());

		List<Tab> tabs = new ArrayList<>();

		tabs.add(new PageTab(Model.of(_T("Activities")), PullRequestActivitiesPage.class, PullRequestActivitiesPage.paramsOf(getPullRequest())) {

			@Override
			public Component render(String componentId) {
				return new PageTabHead(componentId, this) {

					@Override
					protected Link<?> newLink(String componentId, Class<? extends Page> pageClass, PageParameters pageParams) {
						return new ViewStateAwarePageLink<Void>(componentId, pageClass, pageParams, KEY_SCROLL_TOP);
					}

				};
			}

			@Override
			protected Component renderOptions(String componentId) {
				PullRequestActivitiesPage page = (PullRequestActivitiesPage) getPage();
				return page.renderOptions(componentId);
			}

		});
		tabs.add(new PageTab(Model.of(_T("File Changes")), PullRequestChangesPage.class, PullRequestChangesPage.paramsOf(getPullRequest())) {

			@Override
			public Component render(String componentId) {
				return new PageTabHead(componentId, this) {

					@Override
					protected Link<?> newLink(String componentId, Class<? extends Page> pageClass, PageParameters pageParams) {
						return new ViewStateAwarePageLink<Void>(componentId, pageClass, pageParams, KEY_SCROLL_TOP);
					}

				};
			}

		});
		tabs.add(new PageTab(Model.of(_T("Code Comments")), PullRequestCodeCommentsPage.class, PullRequestCodeCommentsPage.paramsOf(getPullRequest())) {
			@Override
			public Component render(String componentId) {
				Fragment fragment = new Fragment(componentId, "codeCommentsTabLinkFrag", PullRequestDetailPage.this);

				// Do not show unresolved only by default as new indicator for
				// code comments tab may also be caused by new activities in
				// resolved issues
				Link<Void> link = new ViewStateAwarePageLink<Void>("link",
						PullRequestCodeCommentsPage.class,
						PullRequestCodeCommentsPage.paramsOf(getPullRequest()), 
						KEY_SCROLL_TOP);
				link.add(AttributeAppender.append("class", new LoadableDetachableModel<String>() {
					@Override
					protected String load() {
						Date updateDate = getPullRequest().getCodeCommentsUpdateDate();
						boolean unviewed = updateDate != null
								&& !getPullRequest().isCodeCommentsVisitedAfter(updateDate);
						boolean unresolved = hasUnresolvedCodeComments();
						if (unviewed && unresolved)
							return "new unresolved";
						else if (unviewed)
							return "new";
						else if (unresolved)
							return "unresolved";
						else
							return "";
					}

				}));
				link.add(new ChangeObserver() {

					@Override
					public Collection<String> findObservables() {
						return Sets.newHashSet(PullRequest.getChangeObservable(getPullRequest().getId()));
					}

				});
				link.setOutputMarkupId(true);
				fragment.add(link);
				link.add(new SpriteImage("indicator", "dot")
						.add(AttributeAppender.replace("data-tippy-content", new LoadableDetachableModel<String>() {

					@Override
					protected String load() {
						Date updateDate = getPullRequest().getCodeCommentsUpdateDate();
						boolean unviewed = updateDate != null
								&& !getPullRequest().isCodeCommentsVisitedAfter(updateDate);
						boolean unresolved = hasUnresolvedCodeComments();
						if (unviewed && unresolved)
							return _T("There are unresolved comments with unviewed activity");
						else if (unresolved)
							return _T("There are unresolved comments");
						else
							return _T("There are unviewed code comment activity");
					}

				})));
				return fragment;
			}
		});

		add(new Tabbable("requestTabs", tabs).setOutputMarkupId(true));
		add(new SideInfoLink("moreInfoDock"));

		RequestCycle.get().getListeners().add(new IRequestCycleListener() {

			@Override
			public void onEndRequest(RequestCycle cycle) {
				if (SecurityUtils.getAuthUser() != null)
					visitInfoService.visitPullRequest(SecurityUtils.getAuthUser(), getPullRequest());
			}

		});
	}

	private boolean requestedForChanges() {
		return getPullRequest().getReviews().stream()
				.anyMatch(it-> it.getStatus() == Status.REQUESTED_FOR_CHANGES);
	}

	private WebMarkupContainer newMoreInfoContainer() {
		return new SideInfoPanel("moreInfo") {

			@Override
			protected Component newBody(String componentId) {
				Fragment fragment = new Fragment(componentId, "moreInfoFrag", PullRequestDetailPage.this) {

					@Override
					protected void onBeforeRender() {
						replace(new BranchLink("targetBranch", getPullRequest().getTarget()));
						super.onBeforeRender();
					}

				};

				var workInProgress = new AtomicBoolean();
				var workInProgressInput = new CheckBox("workInProgress", new IModel<Boolean>() {

					@Override
					public Boolean getObject() {
						return getPullRequest().isWorkInProgress();
					}

					@Override
					public void setObject(Boolean object) {
						workInProgress.set(object);
					}

				}) {

					@Override
					protected void onConfigure() {
						super.onConfigure();
						setVisible(SecurityUtils.canModifyPullRequest(getPullRequest()));
					}

				};
				workInProgressInput.add(new AjaxFormComponentUpdatingBehavior("change") {

					@Override
					protected void onUpdate(AjaxRequestTarget target) {
						var request = getPullRequest();
						if (!SecurityUtils.canModifyPullRequest(request))
							throw new UnauthorizedException();
						pullRequestChangeService.changeWorkInProgress(SecurityUtils.getUser(), request, workInProgress.get());
						notifyPullRequestChange(target);
					}

				});
				fragment.add(workInProgressInput);
				fragment.add(new UserIdentPanel("submitter", getPullRequest().getSubmitter(), Mode.NAME));
				fragment.add(new BranchLink("targetBranch", getPullRequest().getTarget()));

				fragment.add(new MenuLink("changeTargetBranch") {

					@Override
					protected List<MenuItem> getMenuItems(FloatingPanel dropdown) {
						List<MenuItem> menuItems = new ArrayList<>();
						Project project = getProject();
						for (RefFacade ref: project.getBranchRefs()) {
							String branch = GitUtils.ref2branch(ref.getName());
							PullRequest request = getPullRequest();
							if (!branch.equals(request.getTargetBranch()) &&
									(!project.equals(request.getSourceProject()) || !branch.equals(request.getSourceBranch()))) {
								menuItems.add(new MenuItem() {

									@Override
									public String getLabel() {
										return branch;
									}

									@Override
									public WebMarkupContainer newLink(String id) {
										return new AjaxLink<Void>(id) {

											@Override
											protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
												super.updateAjaxAttributes(attributes);
												attributes.getAjaxCallListeners().add(new ConfirmClickListener(
														MessageFormat.format(_T("Do you really want to change target branch to {0}?"), branch)));
											}

											@Override
											public void onClick(AjaxRequestTarget target) {
												var user = SecurityUtils.getUser();
												pullRequestChangeService.changeTargetBranch(user, getPullRequest(), branch);
												notifyPullRequestChange(target);
												dropdown.close();
											}

										};
									}

								});
							}
						}

						return menuItems;
					}

					@Override
					protected void onConfigure() {
						super.onConfigure();
						setVisible(getPullRequest().isOpen() && SecurityUtils.canModifyPullRequest(getPullRequest()));
					}

				});

				if (getPullRequest().getSourceProject() != null) {
					fragment.add(new BranchLink("sourceBranch", getPullRequest().getSource()));
				} else {
					fragment.add(new Label("sourceBranch", "unknown") {

						@Override
						protected void onComponentTag(ComponentTag tag) {
							super.onComponentTag(tag);
							tag.setName("em");
						}

					});
					fragment.add(new WebMarkupContainer("sourceWorkspaces").setVisible(false));
				}

				fragment.add(newMergeStrategyContainer());
				fragment.add(newAutoMergeContainer());
				fragment.add(new ReviewListPanel("reviews") {

					@Override
					protected PullRequest getPullRequest() {
						return PullRequestDetailPage.this.getPullRequest();
					}

				});
				fragment.add(new WebMarkupContainer("reviewerHelp") {

					@Override
					protected void onConfigure() {
						super.onConfigure();
						setVisible(getPullRequest().isOpen() && SecurityUtils.canModifyPullRequest(getPullRequest()));
					}

				});
				fragment.add(newWorkspacesLink());
				fragment.add(new Label("workspaceCount", new IModel<Integer>() {

					@Override
					public Integer getObject() {
						return getPullRequest().getWorkspaces().size();
					}

				}));
				fragment.add(new PullRequestJobsPanel("jobs") {

					@Override
					protected PullRequest getPullRequest() {
						return PullRequestDetailPage.this.getPullRequest();
					}

				});
				fragment.add(new WebMarkupContainer("jobsHelp") {

					@Override
					protected void onConfigure() {
						super.onConfigure();

						boolean hasRequiredJobs = false;
						for (Build build: getPullRequest().getCurrentBuilds()) {
							if (getPullRequest().getBuildRequirement().getRequiredJobs().contains(build.getJobName())) {
								hasRequiredJobs = true;
								break;
							}
						}
						setVisible(hasRequiredJobs);
					}

				});
				fragment.add(new AjaxLink<Void>("assignToMe") {

					@Override
					public void onClick(AjaxRequestTarget target) {
						var assignment = new PullRequestAssignment();
						assignment.setRequest(getPullRequest());
						assignment.setUser(SecurityUtils.getUser());
						pullRequestAssignmentService.create(assignment);
						((BasePage)getPage()).notifyObservableChange(target,
								PullRequest.getChangeObservable(getPullRequest().getId()));
					}

					@Override
					protected void onConfigure() {
						super.onConfigure();
						setVisible(getPullRequest().isOpen()
								&& SecurityUtils.getUser() != null
								&& !getPullRequest().getAssignees().contains(SecurityUtils.getUser())
								&& SecurityUtils.canWriteCode(getProject())
								&& SecurityUtils.canModifyPullRequest(getPullRequest()));
					}
				});
				fragment.add(new AssignmentListPanel("assignments") {

					@Override
					protected PullRequest getPullRequest() {
						return PullRequestDetailPage.this.getPullRequest();
					}

				});
				fragment.add(new WebMarkupContainer("assigneeHelp") {

					@Override
					protected void onConfigure() {
						super.onConfigure();
						setVisible(getPullRequest().isOpen() && SecurityUtils.canModifyPullRequest(getPullRequest()));
					}

				});

				WebMarkupContainer labelsContainer = new WebMarkupContainer("labels") {

					@Override
					protected void onConfigure() {
						super.onConfigure();
						setVisible(!getPullRequest().getLabels().isEmpty() || SecurityUtils.canModifyPullRequest(getPullRequest()));
					}

				};
				labelsContainer.setOutputMarkupId(true);

				if (SecurityUtils.canModifyPullRequest(getPullRequest())) {
					labelsContainer.add(new InplacePropertyEditLink("head") {

						@Override
						protected void onUpdated(IPartialPageRequestHandler handler, Serializable bean, String propertyName) {
							LabelsBean labelsBean = (LabelsBean) bean;
							pullRequestLabelService.sync(getPullRequest(), labelsBean.getLabels());
							handler.add(labelsContainer);
						}

						@Override
						protected String getPropertyName() {
							return "labels";
						}

						@Override
						protected Project getProject() {
							return PullRequestDetailPage.this.getProject();
						}

						@Override
						protected Serializable getBean() {
							return LabelsBean.of(getPullRequest());
						}

						@Override
						protected void onComponentTag(ComponentTag tag) {
							super.onComponentTag(tag);
							tag.setName("a");
						}

					});
				} else {
					labelsContainer.add(new WebMarkupContainer("head"));
				}
				labelsContainer.add(new EntityLabelsPanel<PullRequestLabel>("body", requestModel));
				labelsContainer.add(new WebMarkupContainer("labelsHelp")
						.setVisible(SecurityUtils.canModifyPullRequest(getPullRequest())));
				fragment.add(labelsContainer);

				fragment.add(new EntityReferencePanel("reference") {

					@Override
					protected EntityReference getReference() {
						return getPullRequest().getReference();
					}

				});

				fragment.add(new EntityWatchesPanel("watches") {

					@Override
					protected Project getProject() {
						return PullRequestDetailPage.this.getProject();
					}

					@Override
					protected void onSaveWatch(EntityWatch watch) {
						pullRequestWatchService.createOrUpdate((PullRequestWatch) watch);
					}

					@Override
					protected void onDeleteWatch(EntityWatch watch) {
						pullRequestWatchService.delete((PullRequestWatch) watch);
					}

					@Override
					protected AbstractEntity getEntity() {
						return getPullRequest();
					}

					@Override
					protected boolean isAuthorized(User user) {
						return user.asSubject().isPermitted(new ProjectPermission(getProject(), new ReadCode()));
					}

				});

				WebMarkupContainer actions = new WebMarkupContainer("actions");
				fragment.add(actions);
				if (SecurityUtils.canModifyPullRequest(getPullRequest())) {
					actions.add(new AjaxLink<Void>("synchronize") {

						@Override
						protected void onConfigure() {
							super.onConfigure();
							setVisible(getPullRequest().isOpen());
						}

						@Override
						public void onClick(AjaxRequestTarget target) {
							pullRequestService.reconcileAsync(getPullRequest(), true);
							Session.get().success(_T("Pull request synchronization submitted"));
						}

					});
					actions.add(new Link<Void>("delete") {

						@Override
						public void onClick() {
							PullRequest request = getPullRequest();
							pullRequestService.delete(request);
							var oldAuditContent = VersionedXmlDoc.fromBean(request).toXML();
							auditService.audit(request.getProject(), "deleted pull request \"" + request.getReference().toString(request.getProject()) + "\"", oldAuditContent, null);

							Session.get().success(MessageFormat.format(_T("Pull request {0} deleted"), request.getReference().toString(request.getProject())));

							String redirectUrlAfterDelete = WebSession.get().getRedirectUrlAfterDelete(PullRequest.class);
							if (redirectUrlAfterDelete != null)
								throw new RedirectToUrlException(redirectUrlAfterDelete);
							else
								setResponsePage(ProjectPullRequestsPage.class, ProjectPullRequestsPage.paramsOf(getProject()));
						}

						@Override
						protected void onConfigure() {
							super.onConfigure();
							setEnabled(getPullRequest().getWorkspaces().size() == 0);
						}

						@Override
						protected void onComponentTag(ComponentTag tag) {
							super.onComponentTag(tag);
							configure();
							if (!isEnabled()) {
								tag.append("class", "disabled", " ");
								tag.put("data-tippy-content", _T("Cannot delete pull request as it has workspaces"));
							}
						}

					}.add(new ConfirmClickModifier(_T("Do you really want to delete this pull request?")) {

						@Override
						public boolean isEnabled(Component component) {
							return component.isEnabledInHierarchy();
						}

					}));
				} else {
					actions.add(new WebMarkupContainer("synchronize"));
					actions.add(new WebMarkupContainer("delete"));
					actions.setVisible(false);
					fragment.add(actions);
				}

				fragment.add(new ChangeObserver() {

					@Override
					public Collection<String> findObservables() {
						var requestId = getPullRequest().getId();
						return Set.of(PullRequest.getChangeObservable(requestId),
								Workspace.getPullRequestWorkspacesChangeObservable(requestId));
					}

				});

				fragment.setOutputMarkupId(true);
				return fragment;
			}

			@Override
			protected Component newTitle(String componentId) {
				return new EntityNavPanel<PullRequest>(componentId) {

					@Override
					protected EntityQuery<PullRequest> parse(String queryString, Project project) {
						return PullRequestQuery.parse(project, queryString, true);
					}

					@Override
					protected PullRequest getEntity() {
						return getPullRequest();
					}

					@Override
					protected List<PullRequest> query(EntityQuery<PullRequest> query,
							int offset, int count, ProjectScope projectScope) {
						return pullRequestService.query(SecurityUtils.getSubject(), projectScope!=null?projectScope.getProject():null, query, false, offset, count);
					}

					@Override
					protected CursorSupport<PullRequest> getCursorSupport() {
						return new CursorSupport<PullRequest>() {

							@Override
							public Cursor getCursor() {
								return WebSession.get().getPullRequestCursor();
							}

							@Override
							public void navTo(AjaxRequestTarget target, PullRequest entity, Cursor cursor) {
								WebSession.get().setPullRequestCursor(cursor);
								setResponsePage(getPageClass(), paramsOf(entity));
							}

						};
					}

				};
			}

		};
	}

	private WebMarkupContainer newMergeStrategyContainer() {
		WebMarkupContainer mergeStrategyContainer = new WebMarkupContainer("mergeStrategy");
		mergeStrategyContainer.setOutputMarkupId(true);

		mergeStrategy = getPullRequest().getMergeStrategy();

		var mergeStrategyModel = new PropertyModel<MergeStrategy>(this, "mergeStrategy");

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
				return MergeStrategy.valueOf(id);
			}
			
		};
		DropDownChoice<MergeStrategy> editor =
				new DropDownChoice<MergeStrategy>("editor", mergeStrategyModel, mergeStrategies, renderer) {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(getPullRequest().isOpen() && SecurityUtils.canModifyPullRequest(getPullRequest()));
			}

		};
		editor.add(new OnChangeAjaxBehavior() {

			@Override
			protected void onUpdate(AjaxRequestTarget target) {
				var user = SecurityUtils.getUser();
				pullRequestChangeService.changeMergeStrategy(user, getPullRequest(), mergeStrategy);
				notifyPullRequestChange(target);
			}

		});
		mergeStrategyContainer.add(editor);

		mergeStrategyContainer.add(new Label("viewer", new IModel<String>() {

			@Override
			public String getObject() {
				return getPullRequest().getMergeStrategy().toString();
			}

		}) {

			@Override
			protected void onConfigure() {
				super.onConfigure();

				setVisible(!getPullRequest().isOpen() || !SecurityUtils.canModifyPullRequest(getPullRequest()));
			}

		});

		mergeStrategyContainer.add(new Label("help", new IModel<String>() {

			@Override
			public String getObject() {
				return _T(getPullRequest().getMergeStrategy().getDescription());
			}

		}) {

			@Override
			protected void onConfigure() {
				super.onConfigure();

				setVisible(getPullRequest().isOpen() && SecurityUtils.canModifyPullRequest(getPullRequest()));
			}

		});

		return mergeStrategyContainer;
	}

	private WebMarkupContainer newAutoMergeContainer() {
		WebMarkupContainer autoMergeContainer = new WebMarkupContainer("autoMerge") {
			@Override
			protected void onBeforeRender() {
				Fragment tipsContainer;
				var request = getPullRequest();
				var autoMerge = request.getAutoMerge();
				if (autoMerge.isEnabled()) {
					if (request.isMergeCommitMessageRequired()) {
						tipsContainer = new Fragment("tips", "autoMergeEnabledWithPresetCommitMessageFrag", PullRequestDetailPage.this);					
						WebMarkupContainer link;
						if (SecurityUtils.canModifyPullRequest(getPullRequest()) && SecurityUtils.canWriteCode(getProject())) {
							link = new AjaxLink<Void>("commitMessage") {

								@Override
								public void onClick(AjaxRequestTarget target) {
									var bean = new CommitMessageBean();
									bean.setCommitMessage(getPullRequest().getAutoMerge().getCommitMessage());
									new BeanEditModalPanel<>(target, bean, _T("Preset Commit Message")) {
										@Override
										protected String getCssClass() {
											return "modal-lg commit-message no-autosize";
										}

										@Override
										protected String onSave(AjaxRequestTarget target, CommitMessageBean bean) {
											var request = getPullRequest();
											try {
												pullRequestService.changeAutoMergeCommitMessage(SecurityUtils.getSubject(),
														request, bean.getCommitMessage());
											} catch (NotAcceptableException e) {
												return e.getMessage();
											}
											Session.get().success(_T("Preset commit message updated"));
											close();
											pullRequestService.reconcileAsync(request);
											return null;
										}
									};
								}

							};
						} else {
							link = new DropdownLink("commitMessage") {

								@Override
								protected Component newContent(String id, FloatingPanel dropdown) {
									return new MultilineLabel(id, getPullRequest().getAutoMerge().getCommitMessage())
											.add(AttributeAppender.append("class", "p-3"));
								}

							};
						}
						tipsContainer.add(link);
					} else {
						tipsContainer = new Fragment("tips", "autoMergeEnabledWithoutPresetCommitMessageFrag", PullRequestDetailPage.this);
					}
				} else {
					tipsContainer = new Fragment("tips", "autoMergeDisabledFrag", PullRequestDetailPage.this);
				}
				addOrReplace(tipsContainer);
				var plan = autoMerge.getMergePlan();
				var summary = plan != null ? MergeOptionsPanel.describeStackMerge(plan, stackModel.getObject()) : null;
				addOrReplace(new Label("plan", summary).setVisible(summary != null));

				super.onBeforeRender();
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				var request = getPullRequest();
				setVisible(request.isOpen() && !stackModel.getObject().hasErrors()
						&& (request.getAutoMerge().isEnabled() || !isReadyToMerge()));
			}

		};

		var autoMergeEnabled = new AtomicBoolean();
		var toggleCheck = new CheckBox("toggle", new IModel<>() {

			@Override
			public void detach() {
			}

			@Override
			public Boolean getObject() {
				return getPullRequest().getAutoMerge().isEnabled();
			}

			@Override
			public void setObject(Boolean object) {
				autoMergeEnabled.set(object);
			}

		}) {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(SecurityUtils.canModifyPullRequest(getPullRequest()) && SecurityUtils.canWriteCode(getProject()));
			}

		};
		toggleCheck.add(new AjaxFormComponentUpdatingBehavior("change") {

			@Override
			protected void onUpdate(AjaxRequestTarget target) {
				var request = getPullRequest();
				if (autoMergeEnabled.get()) {
					var preview = mergePreviewModel.getObject();
					boolean offerOptionalCommitMessage = request.getMergeStrategy() == CREATE_MERGE_COMMIT_IF_NECESSARY
							&& (preview == null || preview.getMergeCommitHash() == null);
					if (offerOptionalCommitMessage || request.isMergeCommitMessageRequired()) {
						new ModalPanel(target) {
							@Override
							protected Component newContent(String id) {
								return new MergeOptionsPanel(id, this, getPullRequest(), stackModel.getObject(),
										offerOptionalCommitMessage) {
									@Override
									protected String getTitle() {
										return _T("Preset Commit Message");
									}

									@Override
									protected String operate(AjaxRequestTarget target) {
										var request = PullRequestDetailPage.this.getPullRequest();
										pullRequestService.changeAutoMerge(SecurityUtils.getSubject(), request,
												true, getCommitMessage());
										target.add(autoMergeContainer);
										return null;
									}
								};
							}
						};
					} else {
						pullRequestService.changeAutoMerge(SecurityUtils.getSubject(), request,
								true, request.getAutoMerge().getCommitMessage());
					}
					target.add(autoMergeContainer);
				} else {
					pullRequestService.changeAutoMerge(SecurityUtils.getSubject(), request,
							false, request.getAutoMerge().getCommitMessage());
					target.add(autoMergeContainer);
				}
			}

		});
		autoMergeContainer.add(toggleCheck);

		autoMergeContainer.add(new Label("badge", new IModel<String>() {
			@Override
			public String getObject() {
				return getPullRequest().getAutoMerge().isEnabled() ? "ON" : "OFF";
			}

		}) {
			@Override
			protected void onConfigure() {
				super.onConfigure();
				toggleCheck.configure();
				setVisible(!toggleCheck.isVisible());
			}
		});

		autoMergeContainer.setOutputMarkupPlaceholderTag(true);
		return autoMergeContainer;
	}

	private WebMarkupContainer newStatusBarContainer() {
		WebMarkupContainer statusBarContainer = new WebMarkupContainer("statusBar");

		statusBarContainer.add(new Label("status", new IModel<String>() {

			@Override
			public String getObject() {
				return _T(getPullRequest().getStatus().toString());
			}

		}) {

			@Override
			protected void onInitialize() {
				super.onInitialize();

				add(new ChangeObserver() {

					@Override
					public Collection<String> findObservables() {
						return Sets.newHashSet(PullRequest.getChangeObservable(getPullRequest().getId()));
					}

				});

				add(AttributeAppender.append("class", new IModel<String>() {

					@Override
					public String getObject() {
						PullRequest request = getPullRequest();
						if (request.isDiscarded())
							return " badge-info";
						else if (request.isMerged())
							return " badge-success";
						else
							return " badge-warning";
					}

				}));
				setOutputMarkupId(true);
			}

		});

		statusBarContainer.add(new DropdownLink("clone", AlignPlacement.bottom(6)) {

			@Override
			protected void onInitialize(FloatingPanel dropdown) {
				dropdown.add(AttributeAppender.append("class", "checkout-instruction"));
			}

			@Override
			protected Component newContent(String id, FloatingPanel dropdown) {
				var preview = mergePreviewModel.getObject();
				var mergeRef = preview != null && preview.getMergeCommitHash() != null
						? getPullRequest().getMergeRef()
						: null;
				return new CheckoutInstructionsPanel(id, getPullRequest().getHeadRef(), mergeRef);
			}

		});

		var stackLink = new DropdownLink("stack", AlignPlacement.bottom(6)) {
			@Override
			protected void onInitialize(FloatingPanel dropdown) {
				dropdown.add(AttributeAppender.append("class", "stack-popup"));
			}

			@Override
			protected Component newContent(String id, FloatingPanel dropdown) {
				return new PullRequestStackPanel(id, dropdown, requestModel);
			}
		};
		var stack = stackModel.getObject();
		stackLink.setVisible(stack.isStacked() || stack.hasErrors());
		statusBarContainer.add(stackLink);

		statusBarContainer.add(new BookmarkablePageLink<Void>(
				"newPullRequest",
				NewPullRequestPage.class,
				NewPullRequestPage.paramsOf(getProject())));

		return statusBarContainer;
	}

	private Component newBlockingAncestor() {
		return new WebMarkupContainer("blockedByAncestor") {
			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(blockingAncestorModel.getObject() != null);
			}

			@Override
			protected void onBeforeRender() {
				var ancestor = blockingAncestorModel.getObject();
				var blocker = new ViewStateAwarePageLink<Void>("blocker", PullRequestActivitiesPage.class,
						PullRequestActivitiesPage.paramsOf(ancestor));
				blocker.add(new Label("number", "#" + ancestor.getNumber()));
				addOrReplace(blocker);
				super.onBeforeRender();
			}
		};
	}

	private boolean isReadyToMerge() {
		var request = getPullRequest();
		return request.isOpen() && blockingAncestorModel.getObject() == null
				&& request.checkOwnMergeCondition(mergePreviewModel.getObject()) == null;
	}

	private Component newWorkspacesLink() {
		return new DropdownLink("workspaces") {

			@Override
			protected Component newContent(String id, FloatingPanel dropdown) {
				return new WorkspaceSpecListPanel(id) {

					@Override
					protected Project getProject() {
						return getPullRequest().getProject();
					}

					@Override
					protected String getBranch() {
						if (getPullRequest().getSourceProject() != null) {
							return getPullRequest().getSourceBranch();
						} else {
							return null;
						}
					}

					@Override
					protected ObjectId getCommitId() {
						return getPullRequest().getLatestUpdate().getHeadCommit().copy();
					}

					@Override
					protected PullRequest getPullRequest() {
						return PullRequestDetailPage.this.getPullRequest();
					}

					@Override
					protected boolean isOnInfoVisible() {
						return false;
					}

				};
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				var request = getPullRequest();
				setVisible(!request.getProject().getHierarchyWorkspaceSpecs().isEmpty()
						&& SecurityUtils.canCreateWorkspaces(request.getProject()));
			}

		};
	}

	private WebMarkupContainer newDescriptionContainer() {
		PullRequest request = getPullRequest();

		var descriptionContainer = new WebMarkupContainer("description");
		descriptionContainer.add(new UserIdentPanel("submitter", request.getSubmitter(), Mode.AVATAR_AND_NAME));
		descriptionContainer.add(new Label("submitDate", DateUtils.formatAge(request.getSubmitDate()))
			.add(new AttributeAppender("data-tippy-content", DateUtils.formatDateTime(request.getSubmitDate()))));
		
		descriptionContainer.add(new CommentPanel("content") {

			@Override
			protected String getComment() {
				return getPullRequest().getDescription();
			}

			@Override
			protected void onSaveComment(AjaxRequestTarget target, String comment) {
				var user = SecurityUtils.getUser();
				pullRequestChangeService.changeDescription(user, getPullRequest(), comment);
				((BasePage)getPage()).notifyObservableChange(target,
						PullRequest.getChangeObservable(getPullRequest().getId()));
			}

			@Nullable
			@Override
			protected String getAutosaveKey() {
				return "pull-request:" + getPullRequest().getId() + ":description"; 
			}

			@Override
			protected Project getProject() {
				return getPullRequest().getTargetProject();
			}

			@Override
			protected List<User> getParticipants() {
				return getPullRequest().getParticipants();
			}
			
			@Override
			protected AttachmentSupport getAttachmentSupport() {
				return new ProjectAttachmentSupport(getProject(), getPullRequest().getUUID(), 
						SecurityUtils.canManagePullRequests(getProject()));
			}

			@Override
			protected boolean canManageComment() {
				return SecurityUtils.canModifyPullRequest(getPullRequest());
			}

			@Override
			protected String getRequiredLabel() {
				return null;
			}

			@Override
			protected String getEmptyDescription() {
				return _T("No description");
			}
			
			@Override
			protected ContentVersionSupport getContentVersionSupport() {
				return new ContentVersionSupport() {

					@Override
					public long getVersion() {
						return 0;
					}
					
				};
			}

			@Override
			protected DeleteCallback getDeleteCallback() {
				return null;
			}

			@Override
			protected ReactionSupport getReactionSupport() {
				return new ReactionSupport() {

					@Override
					public Collection<? extends EntityReaction> getReactions() {
						return getPullRequest().getReactions();
					}
	
					@Override
					public void onToggleEmoji(AjaxRequestTarget target, String emoji) {
						pullRequestReactionService.toggleEmoji(SecurityUtils.getUser(), getPullRequest(), emoji);
					}
				};
			}
			
			@Override
			protected Component newMoreActions(String id) {
				var fragment = new Fragment(id, "moreDescriptionActionsFrag", PullRequestDetailPage.this) {

					@Override
					protected void onConfigure() {
						super.onConfigure();
						setVisible(getPullRequest().getDescriptionRevisionCount() != 0);
					}

				};
				fragment.add(new CommentHistoryLink("history") {

					@Override
					protected Collection<? extends CommentRevision> getCommentRevisions() {
						return getPullRequest().getDescriptionRevisions();
					}

					@Override
					protected void onConfigure() {
						super.onConfigure();
						setVisible(getPullRequest().getDescriptionRevisionCount() != 0);
					}

				});
				return fragment;
			}
		});

		return descriptionContainer;
	}
	
	private WebMarkupContainer newSummaryContributions() {
		return new ListView<PullRequestSummaryPart>("contributions",
				new LoadableDetachableModel<List<PullRequestSummaryPart>>() {

			@Override
			protected List<PullRequestSummaryPart> load() {
				List<PullRequestSummaryContribution> contributions = new ArrayList<>(summaryContributions);
				contributions.sort(Comparator.comparing(PullRequestSummaryContribution::getOrder));

				List<PullRequestSummaryPart> parts = new ArrayList<>();
				for (PullRequestSummaryContribution contribution: contributions)
					parts.addAll(contribution.getParts(getPullRequest()));

				return parts;
			}

		}) {

			@Override
			protected void populateItem(ListItem<PullRequestSummaryPart> item) {
				PullRequestSummaryPart part = item.getModelObject();
				item.add(new Label("head", part.getReportName()));
				item.add(part.render("body"));
			}

		};
	}

	private boolean canOperateOnPullRequest() {
		return SecurityUtils.getAuthUser() != null && SecurityUtils.canWorkOnProject(getProject());
	}

	private Component newUpdateSourceBranchLink() {
		return new MenuLink("updateSourceBranch") {

			@Override
			protected List<MenuItem> getMenuItems(FloatingPanel dropdown) {
				var menuItems = new ArrayList<MenuItem>();
				menuItems.add(new MenuItem() {
					@Override
					public String getLabel() {
						return _T("Merge");
					}

					@Override
					public WebMarkupContainer newLink(String id) {
						return new AjaxLink<Void>(id) {

							@Override
							public void onClick(AjaxRequestTarget target) {
								dropdown.close();
								var request = getPullRequest();
								var targetHead = request.getTarget().getObjectId();
								var sourceHead = request.getSourceHead();
								var updateId = request.getLatestUpdate().getId();
								var targetBranch = request.getTargetBranch();
								var result = prepareSourceBranchUpdate(true);
								if (result.commitId() != null) {
									var mergeCommit = getProject().getRevCommit(result.commitId(), true);
									var bean = new CommitMessageBean();
									bean.setCommitMessage(mergeCommit.getFullMessage());
									new BeanEditModalPanel<>(target, bean, _T("Specify Commit Message")) {
										@Override
										protected String getCssClass() {
											return "modal-lg commit-message no-autosize";
										}

										@Override
										protected boolean isDirtyAware() {
											return false;
										}

										@Override
										protected String onSave(AjaxRequestTarget target, CommitMessageBean bean) {
											var request = getPullRequest();
											var user = SecurityUtils.getAuthUser();
											var protection = request.getSourceProject().getBranchProtection(request.getSourceBranch(), user);
											var errorMessage = protection.checkCommitMessage(bean.getCommitMessage(), true);
											if (errorMessage != null)
												return errorMessage;
											if (updateId.equals(request.getLatestUpdate().getId()) && targetBranch.equals(request.getTargetBranch())
													&& targetHead.equals(request.getTarget().getObjectId())
													&& sourceHead.equals(request.getSourceHead())) {
												var amendedCommitId = gitService.amendCommit(request.getProject(), mergeCommit.copy(),
														mergeCommit.getAuthorIdent(), mergeCommit.getCommitterIdent(),
														bean.getCommitMessage());
												updateSourceBranch(amendedCommitId, sourceHead);
												getSession().success(_T("Source branch updated successfully"));
											} else {
												getSession().warn(_T("Target or source branch is updated. Please try again"));
											}
											close();
											return null;
										}

									};
								} else {
									getSession().error(result.errorMessage());
								}
							}
						};
					}
				});
				menuItems.add(new MenuItem() {
					@Override
					public String getLabel() {
						return _T("Rebase");
					}

					@Override
					public WebMarkupContainer newLink(String id) {
						return new AjaxLink<Void>(id) {

							@Override
							public void onClick(AjaxRequestTarget target) {
								dropdown.close();
								var request = getPullRequest();
								var targetHead = request.getTarget().getObjectId();
								var sourceHead = request.getSourceHead();
								var updateId = request.getLatestUpdate().getId();
								var targetBranch = request.getTargetBranch();
								var result = prepareSourceBranchUpdate(false);
								if (result.commitId() != null) {
									new ConfirmModalPanel(target) {

										@Override
										protected void onConfirm(AjaxRequestTarget target) {
											var request = getPullRequest();
											if (updateId.equals(request.getLatestUpdate().getId()) && targetBranch.equals(request.getTargetBranch())
													&& targetHead.equals(request.getTarget().getObjectId())
													&& sourceHead.equals(request.getSourceHead())) {
												updateSourceBranch(result.commitId(), sourceHead);
												getSession().success(_T("Source branch updated successfully"));
											} else {
												getSession().warn(_T("Target or source branch is updated. Please try again"));
											}
										}

										@Override
										protected String getConfirmInput() {
											return null;
										}

										@Override
										protected String getConfirmMessage() {
											return _T("You are rebasing source branch on top of target branch");
										}
									};
								} else {
									getSession().error(result.errorMessage());
								}
							}
						};
					}
				});
				return menuItems;
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				var sourceProject = getPullRequest().getSourceProject();
				setVisible(canOperateOnPullRequest() && sourceProject != null
						&& SecurityUtils.canWriteCode(sourceProject)
						&& SecurityUtils.canWorkOnProject(sourceProject));
			}
		};
	}

	private boolean canReview() {
		var request = getPullRequest();
		if (!canOperateOnPullRequest() || !request.isOpen())
			return false;
		var review = request.getReview(SecurityUtils.getAuthUser());
		return review != null && review.getStatus() == PENDING;
	}

	@Override
	public void onEvent(IEvent<?> event) {
		super.onEvent(event);
		if (event.getPayload() instanceof CodeCommentDraftsChanged changed && changed.hasPublishedDrafts())
			notifyPullRequestChange(changed.getHandler());
	}

	private ChangeObserver newDraftsObserver() {
		return new ChangeObserver() {

			@Override
			public Collection<String> findObservables() {
				return Set.of(PullRequest.getChangeObservable(getPullRequest().getId()));
			}

			@Override
			public void onEvent(Component component, IEvent<?> event) {
				super.onEvent(component, event);
				// Publishing drafts already refreshes this component via the pull request observable.
				// Creating or deleting private drafts only triggers a local refresh.
				if (event.getPayload() instanceof CodeCommentDraftsChanged changed && !changed.hasPublishedDrafts())
					changed.getHandler().add(component);
			}
		};
	}

	private Component newDraftsNotice() {
		var notice = new WebMarkupContainer("drafts") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(draftCountModel.getObject() > 0);
			}
		};
		notice.add(newPublishDraftsLink("publish", false));
		return notice;
	}

	protected Component newPublishDraftsLink(String id, boolean compact) {
		var link = new ModalLink(id) {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(draftCountModel.getObject() > 0);
			}

			@Override
			protected Component newContent(String id, ModalPanel modal) {
				return new PublishDraftsPanel(id, modal, latestUpdateId) {

					@Override
					protected boolean canReview() {
						return PullRequestDetailPage.this.canReview();
					}
				};
			}
		};
		link.add(new Label("label", (IModel<String>) () -> {
			long count = draftCountModel.getObject();
			if (compact)
				return count == 1 ? _T("1 draft") : MessageFormat.format(_T("{0} drafts"), count);
			else
				return count == 1 ? _T("1 draft code comment or reply to publish")
						: MessageFormat.format(_T("{0} draft code comments or replies to publish"), count);
		}));
		if (compact) {
			link.setOutputMarkupPlaceholderTag(true);
			link.add(newDraftsObserver());
		}
		return link;
	}

	private WebMarkupContainer newOperationsContainer() {
		WebMarkupContainer operationsContainer = new WebMarkupContainer("requestOperations");
		operationsContainer.add(new ChangeObserver() {

			@Override
			public Collection<String> findObservables() {
				return Set.of(PullRequest.getChangeObservable(getPullRequest().getId()));
			}

			@Override
			public void onObservableChanged(IPartialPageRequestHandler handler, Collection<String> changedObservables) {
				super.onObservableChanged(handler, changedObservables);
				handler.appendJavaScript("setTimeout(function() {$(window).resize();}, 0);");
			}

		});

		operationsContainer.setOutputMarkupPlaceholderTag(true);
		operationsContainer.setVisible(canOperateOnPullRequest());

		operationsContainer.add(new ModalLink("approve") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(canReview());
			}

			@Override
			protected Component newContent(String id, ModalPanel modal) {
				return new CommentableOperationPanel(id, modal, latestUpdateId) {

					@Override
					protected String operate(AjaxRequestTarget target) {
						if (canReview()) {
							pullRequestReviewService.submitDecision(SecurityUtils.getSubject(), getLatestUpdate(), true, this::getComment);
							notifyPullRequestChange(target);
							Session.get().success(_T("Approved"));
							return null;
						} else {
							return _T("Cannot perform this operation now");
						}
					}

					@Override
					protected String getTitle() {
						return _T("Confirm Approve");
					}
				};
			}

		});

		operationsContainer.add(new ModalLink("requestForChanges") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(canReview());
			}

			@Override
			protected Component newContent(String id, ModalPanel modal) {
				return new CommentableOperationPanel(id, modal, latestUpdateId) {

					@Override
					protected String operate(AjaxRequestTarget target) {
						if (canReview()) {
							pullRequestReviewService.submitDecision(SecurityUtils.getSubject(), getLatestUpdate(), false, this::getComment);
							notifyPullRequestChange(target);
							Session.get().success(_T("Requested For changes"));
							return null;
						} else {
							return _T("Cannot perform this operation now");
						}
					}

					@Override
					protected String getTitle() {
						return _T("Confirm Request For Changes");
					}
				};
			}

		});

		operationsContainer.add(new ModalLink("merge") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(SecurityUtils.canWriteCode(getProject()) && isReadyToMerge());
			}

			@Override
			protected Component newContent(String id, ModalPanel modal) {
				return new ManualMergePanel(id, modal, getPullRequest(), stackModel.getObject()) {

					@Override
					protected void onCompleted(AjaxRequestTarget target) {
						notifyPullRequestChange(target);
					}
				};
			}

		});

		operationsContainer.add(new ModalLink("discard") {

			private boolean canOperate() {
				return getPullRequest().isOpen() && SecurityUtils.canModifyPullRequest(getPullRequest());
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(canOperate());
			}

			@Override
			protected Component newContent(String id, ModalPanel modal) {
				return new CommentableOperationPanel(id, modal, latestUpdateId) {

					@Override
					protected String operate(AjaxRequestTarget target) {
						if (canOperate()) {
							pullRequestService.discard(SecurityUtils.getUser(), getPullRequest(), getComment());
							notifyPullRequestChange(target);
							return null;
						} else {
							return _T("Cannot perform this operation now");
						}
					}

					@Override
					protected String getTitle() {
						return _T("Confirm Discard");
					}
				};
			}

		});

		operationsContainer.add(new ModalLink("reopen") {

			private boolean canOperate() {
				PullRequest request = getPullRequest();
				return SecurityUtils.canModifyPullRequest(request) && request.checkReopenCondition() == null;
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(canOperate());
			}

			@Override
			protected Component newContent(String id, ModalPanel modal) {
				return new CommentableOperationPanel(id, modal, latestUpdateId) {

					@Override
					protected String operate(AjaxRequestTarget target) {
						if (canOperate()) {
							pullRequestService.reopen(SecurityUtils.getUser(), getPullRequest(), getComment());
							notifyPullRequestChange(target);
							return null;
						} else {
							return _T("Cannot perform this operation now");
						}
					}

					@Override
					protected String getTitle() {
						return _T("Confirm Reopen");
					}
				};
			}

		});

		operationsContainer.add(new ModalLink("deleteSourceBranch") {

			@Override
			protected void disableLink(ComponentTag tag) {
				super.disableLink(tag);
				tag.append("class", "disabled", " ");
				tag.put("data-tippy-content", _T("Cannot delete source branch as it has workspaces"));
			}

			private boolean canOperate() {
				PullRequest request = getPullRequest();
				return request.checkDeleteSourceBranchCondition() == null
						&& SecurityUtils.canModifyPullRequest(request)
						&& SecurityUtils.canDeleteBranch(request.getSourceProject(), request.getSourceBranch());
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				if (canOperate()) {
					setVisible(true);
					setEnabled(workspaceService.count(getPullRequest().getSourceProject(), getPullRequest().getSourceBranch()) == 0); 
				} else {
					setVisible(false);
				}
			}

			@Override
			protected Component newContent(String id, ModalPanel modal) {
				return new CommentableOperationPanel(id, modal, latestUpdateId) {

					@Override
					protected String operate(AjaxRequestTarget target) {
						if (canOperate()) {
							pullRequestService.deleteSourceBranch(SecurityUtils.getUser(), getPullRequest(), getComment());
							notifyPullRequestChange(target);
							Session.get().success(_T("Deleted source branch"));
							return null;
						} else {
							return _T("Cannot perform this operation now");
						}
					}

					@Override
					protected String getTitle() {
						return _T("Confirm Delete Source Branch");
					}
				};
			}

		});

		operationsContainer.add(new ModalLink("restoreSourceBranch") {

			private boolean canOperate() {
				PullRequest request = getPullRequest();
				return request.checkRestoreSourceBranchCondition() == null
						&& SecurityUtils.canModifyPullRequest(request)
						&& SecurityUtils.canWriteCode(request.getSourceProject());
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(canOperate());
			}

			@Override
			protected Component newContent(String id, ModalPanel modal) {
				return new CommentableOperationPanel(id, modal, latestUpdateId) {

					@Override
					protected String operate(AjaxRequestTarget target) {
						if (canOperate()) {
							pullRequestService.restoreSourceBranch(SecurityUtils.getUser(), getPullRequest(), getComment());
							notifyPullRequestChange(target);
							Session.get().success(_T("Restored source branch"));
							return null;
						} else {
							return _T("Cannot perform this operation now");
						}
					}

					@Override
					protected String getTitle() {
						return _T("Confirm Restore Source Branch");
					}
				};
			}

		});

		return operationsContainer;
	}

	private void previewSourceUpdate() {
		var request = getPullRequest();
		var update = request.getLatestUpdate();
		var sourceHead = update.getHeadCommitId();
		var targetHead = request.getTarget().getObjectId(false);
		if (targetHead == null || !sourceHead.equals(request.getSourceHead())) {
			getSession().warn(_T("Target or source branch is updated. Please try again"));
			return;
		}

		var project = request.getProject();
		var result = pullRequestService.calculateSourceMerge(request, targetHead, userService.getSystem(),
				"Source update preview of pull request #" + request.getNumber());
		var state = new RevisionComparePage.State();
		var failure = result.failure();
		if (failure == null) {
			state.leftSide = new ProjectAndRevision(project, sourceHead.name());
			state.rightSide = new ProjectAndRevision(project, result.commit().name());
		} else {
			var base = update.getComparisonBase(targetHead);
			if (base == null) {
				getSession().warn(failure.describe());
				return;
			}
			state.leftSide = new ProjectAndRevision(project, base.commit().name());
			state.rightSide = new ProjectAndRevision(project, targetHead.name());
		}
		state.sourceUpdatePreview = true;
		state.compareWithMergeBase = false;
		setResponsePage(new RevisionComparePage(RevisionComparePage.paramsOf(project, state)));
	}

	private record SourceBranchUpdateResult(@Nullable ObjectId commitId, @Nullable String errorMessage) implements Serializable {

		static SourceBranchUpdateResult failed(String errorMessage) {
			return new SourceBranchUpdateResult(null, errorMessage);
		}
	}

	private SourceBranchUpdateResult prepareSourceBranchUpdate(boolean updateByMerge) {
		var request = getPullRequest();
		SecurityUtils.checkWorkOnProject(request.getTargetProject());
		SecurityUtils.checkWorkOnProject(request.getSourceProject());
		var user = SecurityUtils.getAuthUser();
		var project = request.getProject();
		var protection = request.getSourceProject().getBranchProtection(request.getSourceBranch(), user);

		ObjectId sourceHead = request.getSourceHead();
		ObjectId targetHead = request.getTarget().getObjectId();
		if (!request.getLatestUpdate().getHeadCommitId().equals(sourceHead))
			return SourceBranchUpdateResult.failed(_T("Target or source branch is updated. Please try again"));

		PullRequestMergeResult result;
		if (updateByMerge) {
			String commitMessage;
			if (!request.getSourceProject().equals(project)) {
				commitMessage = MessageFormat.format(_T("Merge branch \"{0}\" of project \"{1}\" into branch \"{2}\""), 
						request.getTargetBranch(), project.getPath(), request.getSourceBranch());
			} else {
				commitMessage = MessageFormat.format(_T("Merge branch \"{0}\" into branch \"{1}\""), 
						request.getTargetBranch(), request.getSourceBranch());
			}
			result = pullRequestService.calculateSourceMerge(request, targetHead, user, commitMessage);
		} else {
			result = pullRequestService.calculateSourceRebase(request, targetHead, user);
		}
		if (result.failure() != null)
			return SourceBranchUpdateResult.failed(result.failure().describeCause());
		var commitId = result.commit();
		if (protection.isReviewRequiredForPush(project, sourceHead, commitId, new HashMap<>()))
			return SourceBranchUpdateResult.failed(_T("Review required for this change. Submit pull request instead"));
		var buildRequirement = protection.getBuildRequirement(project, sourceHead, commitId, new HashMap<>());
		if (!buildRequirement.getRequiredJobs().isEmpty())
			return SourceBranchUpdateResult.failed(_T("This change needs to be verified by some jobs. Submit pull request instead"));
		if (protection.isCommitSignatureRequired()
				&& !project.hasValidCommitSignature(project.getRevCommit(targetHead, true))) {
			return SourceBranchUpdateResult.failed(_T("No valid signature for head commit of target branch"));
		}
		if (protection.isCommitSignatureRequiredButNoSigningKey()) {
			return SourceBranchUpdateResult.failed(_T("Commit signature required but no GPG signing key specified"));
		}
		var error = gitService.checkCommitMessages(protection, project, sourceHead, commitId, new HashMap<>());
		if (error != null)
			return SourceBranchUpdateResult.failed(MessageFormat.format(
					_T("Error validating commit message of \"{0}\": {1}"), error.getCommitId().name(), error.getErrorMessage()));

		return new SourceBranchUpdateResult(commitId, null);
	}

	private void updateSourceBranch(ObjectId commitId, ObjectId expectedHead) {
		var request = getPullRequest();
		SecurityUtils.checkWorkOnProject(request.getTargetProject());
		SecurityUtils.checkWorkOnProject(request.getSourceProject());
		if (!request.getSourceProject().equals(request.getTargetProject()))
			gitService.fetch(request.getSourceProject(), request.getTargetProject(), commitId.name());
		gitService.updateRef(request.getSourceProject(), request.getSourceRef(), commitId, expectedHead);
	}

	@Override
	protected void onDetach() {
		requestModel.detach();
		stackModel.detach();
		blockingAncestorModel.detach();
		mergePreviewModel.detach();
		draftCountModel.detach();
		super.onDetach();
	}

	public static PageParameters paramsOf(PullRequest pullRequest) {
		return paramsOf(pullRequest.getProject(), pullRequest.getNumber());
	}

	public static PageParameters paramsOf(Project project, Long pullRequestNumber) {
		PageParameters params = ProjectPage.paramsOf(project);
		params.add(PARAM_REQUEST, pullRequestNumber);
		return params;
	}

	private boolean hasUnresolvedCodeComments() {
		return getPullRequest().getCodeComments().stream().anyMatch(it -> !it.isDraft() && !it.isResolved());
	}

	protected List<CodeComment> getVisibleCodeComments() {
		return getPullRequest().getVisibleCodeComments(SecurityUtils.getAuthUser());
	}

	@Override
	public PullRequest getPullRequest() {
		return requestModel.getObject();
	}

	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(JavaScriptHeaderItem.forReference(new PullRequestDetailResourceReference()));		
		response.render(OnDomReadyHeaderItem.forScript(String.format( "onedev.server.pullRequestDetail.onDomReady('%s');", KEY_SCROLL_TOP)));
	}

	@Override
	protected boolean isPermitted() {
		return SecurityUtils.canReadCode(getProject());
	}

	@Override
	protected Component newProjectTitle(String componentId) {
		Fragment fragment = new Fragment(componentId, "projectTitleFrag", this);
		fragment.add(new BookmarkablePageLink<Void>("pullRequests", ProjectPullRequestsPage.class,
				ProjectPullRequestsPage.paramsOf(getProject(), 0)));
		fragment.add(new Label("pullRequestNumber", getPullRequest().getReference().toString(getProject())));
		return fragment;
	}

	@Override
	protected String getPageTitle() {
		return "PR " + getPullRequest().getReference().toString(getProject()) + ": " + getPullRequest().getTitle();
	}

	@Override
	protected BookmarkablePageLink<Void> navToProject(String componentId, Project project) {
		if (project.isCodeManagement() && SecurityUtils.canReadCode(project))
			return new ViewStateAwarePageLink<Void>(componentId, ProjectPullRequestsPage.class, ProjectPullRequestsPage.paramsOf(project, 0));
		else
			return new ViewStateAwarePageLink<Void>(componentId, ProjectOverviewPage.class, ProjectOverviewPage.paramsOf(project.getId()));
	}

	private void notifyPullRequestChange(IPartialPageRequestHandler handler) {
		notifyObservableChange(handler, PullRequest.getChangeObservable(getPullRequest().getId()));
	}

	@Override
	public List<ChatTool> getChatTools() {
		var tools = super.getChatTools();
		var pullRequest = getPullRequest();
		var requestId = pullRequest.getId();
		tools.add(wrapForChat(new GetPullRequest(requestId)));
		tools.add(wrapForChat(new GetPullRequestComments(requestId)));

		var projectId = pullRequest.getProject().getId();
		var oldCommitId = pullRequest.getComparisonBase().commit();
		var newCommitId = ObjectId.fromString(pullRequest.getLatestUpdate().getHeadCommitHash());
		tools.addAll(wrapForChat(ToolUtils.getDiffTools(projectId, oldCommitId, newCommitId, requestId)));
		return tools;
	}

}
