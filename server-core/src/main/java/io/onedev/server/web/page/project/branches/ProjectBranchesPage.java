package io.onedev.server.web.page.project.branches;

import static io.onedev.server.entityreference.ReferenceUtils.transformReferences;
import static io.onedev.server.web.translation.Translation._T;

import java.io.Serializable;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.inject.Inject;

import org.apache.commons.validator.routines.PercentValidator;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.IAjaxIndicatorAware;
import org.apache.wicket.ajax.form.AjaxFormComponentUpdatingBehavior;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.ajax.markup.html.form.AjaxButton;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.extensions.markup.html.repeater.data.grid.ICellPopulator;
import org.apache.wicket.extensions.markup.html.repeater.data.table.AbstractColumn;
import org.apache.wicket.extensions.markup.html.repeater.data.table.DataTable;
import org.apache.wicket.extensions.markup.html.repeater.data.table.IColumn;
import org.apache.wicket.extensions.markup.html.repeater.util.SortableDataProvider;
import org.apache.wicket.feedback.FencedFeedbackPanel;
import org.apache.wicket.markup.ComponentTag;
import org.apache.wicket.markup.head.CssHeaderItem;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.html.form.TextField;
import org.apache.wicket.markup.html.link.AbstractLink;
import org.apache.wicket.markup.html.link.BookmarkablePageLink;
import org.apache.wicket.markup.html.link.Link;
import org.apache.wicket.markup.html.panel.Fragment;
import org.apache.wicket.markup.repeater.Item;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.LoadableDetachableModel;
import org.apache.wicket.model.Model;
import org.apache.wicket.request.cycle.RequestCycle;
import org.apache.wicket.request.mapper.parameter.PageParameters;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.revwalk.RevCommit;
import org.jspecify.annotations.Nullable;

import com.google.common.base.Preconditions;

import io.onedev.server.entityreference.LinkTransformer;
import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.git.BlobIdent;
import io.onedev.server.git.GitUtils;
import io.onedev.server.git.service.AheadBehind;
import io.onedev.server.git.service.GitService;
import io.onedev.server.git.service.RefFacade;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.search.entity.pullrequest.OpenCriteria;
import io.onedev.server.search.entity.pullrequest.PullRequestQuery;
import io.onedev.server.search.entity.pullrequest.PullRequestQueryLexer;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.BuildService;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.service.PullRequestService.BranchPair;
import io.onedev.server.util.Path;
import io.onedev.server.util.PathNode;
import io.onedev.server.util.ProjectAndBranch;
import io.onedev.server.web.asset.emoji.Emojis;
import io.onedev.server.web.behavior.OnTypingDoneBehavior;
import io.onedev.server.web.component.branch.choice.BranchSingleChoice;
import io.onedev.server.web.component.commit.status.CommitStatusLink;
import io.onedev.server.web.component.contributorpanel.ContributorPanel;
import io.onedev.server.web.component.datatable.DefaultDataTable;
import io.onedev.server.web.component.floating.FloatingPanel;
import io.onedev.server.web.component.link.ArchiveMenuLink;
import io.onedev.server.web.component.link.DropdownLink;
import io.onedev.server.web.component.link.ViewStateAwarePageLink;
import io.onedev.server.web.component.modal.ModalLink;
import io.onedev.server.web.component.modal.ModalPanel;
import io.onedev.server.web.component.workspace.speclist.WorkspaceSpecListPanel;
import io.onedev.server.web.editable.BeanContext;
import io.onedev.server.web.editable.BeanEditor;
import io.onedev.server.web.page.project.ProjectPage;
import io.onedev.server.web.page.project.blob.ProjectBlobPage;
import io.onedev.server.web.page.project.commits.CommitDetailPage;
import io.onedev.server.web.page.project.compare.RevisionComparePage;
import io.onedev.server.web.page.project.overview.ProjectOverviewPage;
import io.onedev.server.web.page.project.pullrequests.ProjectPullRequestsPage;
import io.onedev.server.web.page.project.pullrequests.create.NewPullRequestPage;
import io.onedev.server.web.page.project.pullrequests.detail.activities.PullRequestActivitiesPage;
import io.onedev.server.web.util.LoadableDetachableDataProvider;
import io.onedev.server.web.util.paginghistory.PagingHistorySupport;
import io.onedev.server.web.util.paginghistory.ParamPagingHistorySupport;
import io.onedev.server.workspace.WorkspaceService;

public class ProjectBranchesPage extends ProjectPage {

	private static final String PARAM_PAGE = "page";
	
	private static final String PARAM_BASE = "base";
	
	private static final String PARAM_QUERY = "query";
	
	// use a small page size to load page quickly
	private static final int PAGE_SIZE = 10;

	@Inject
	private PullRequestService pullRequestService;
	
	@Inject
	private GitService gitService;

	@Inject
	private BuildService buildService;

	@Inject
	private WorkspaceService workspaceService;

	private String baseBranch;
	
	private IModel<Map<String, RefFacade>> branchesModel = new LoadableDetachableModel<Map<String, RefFacade>>() {

		@Override
		protected Map<String, RefFacade> load() {
			Map<String, RefFacade> refs = new LinkedHashMap<>();
			for (RefFacade ref: getProject().getBranchRefs()) {
				String branch = GitUtils.ref2branch(ref.getName());
				if (query == null || branch.toLowerCase().contains(query.trim().toLowerCase()))
					refs.put(branch, ref);
			}
			return refs;
		}
		
	};
	
	private final IModel<Map<BranchPair, PullRequest>> effectiveRequestsModel = new LoadableDetachableModel<>() {

		@Override
		protected Map<BranchPair, PullRequest> load() {
			var base = new ProjectAndBranch(getProject(), baseBranch);
			var counts = aheadBehindsModel.getObject();
			var pairs = new ArrayList<BranchPair>();
			getBranchesToDisplay().forEach(ref -> {
				var branch = new ProjectAndBranch(getProject(), GitUtils.ref2branch(ref.getName()));
				var ab = counts.get(ref.getObjectId());
				if (ab.getAhead() != 0)
					pairs.add(new BranchPair(base, branch));
				if (ab.getBehind() != 0)
					pairs.add(new BranchPair(branch, base));
			});
			return pullRequestService.queryEffectives(pairs);
		}

	};
	
	private BranchSingleChoice baseChoice;

	private TextField<String> searchField;
	
	private DataTable<RefFacade, Void> branchesTable;
	
	private String query;
	
	private boolean typing;
	
	private final IModel<Map<ObjectId, AheadBehind>> aheadBehindsModel = 
			new LoadableDetachableModel<Map<ObjectId, AheadBehind>>() {

		@Override
		protected Map<ObjectId, AheadBehind> load() {
			List<ObjectId> compareIds = getCommitIdsToDisplay();
			
			RefFacade baseRef = Preconditions.checkNotNull(getProject().getBranchRef(baseBranch));
			return gitService.getAheadBehinds(getProject(), baseRef.getObjectId(), compareIds);
		}
	};
	
	private final IModel<Map<Integer, String>> aheadBehindWidthModel = new LoadableDetachableModel<Map<Integer, String>>() {

		@Override
		protected Map<Integer, String> load() {
			/* 
			 * Normalize ahead behind bar width in order not to make most bar very narrow if there 
			 * is a vary large value.
			 */
			Map<Integer, String> map = new HashMap<>();
			for (AheadBehind ab: aheadBehindsModel.getObject().values()) {
				map.put(ab.getAhead(), "0");
				map.put(ab.getBehind(), "0");
			}
			List<Integer> abValues = new ArrayList<>(map.keySet());
			for (Iterator<Integer> it = abValues.iterator(); it.hasNext();) {
				if (it.next().equals(0))
					it.remove();
			}
			Collections.sort(abValues);
			for (int i=0; i<abValues.size(); i++) {
				double percent = (i+1.0d)/abValues.size();
				map.put(abValues.get(i), PercentValidator.getInstance().format(percent, "0.00000%", Locale.US));
			}
			return map;
		}
		
	};
	
	private final PagingHistorySupport pagingHistorySupport;
	
	public static PageParameters paramsOf(Project project, @Nullable String baseBranch, @Nullable String query) {
		PageParameters params = paramsOf(project);
		if (baseBranch != null)
			params.add(PARAM_BASE, baseBranch);
		if (query != null)
			params.add(PARAM_QUERY, query);
		return params;
	}
	
	public ProjectBranchesPage(PageParameters params) {
		super(params);
		
		baseBranch = params.get(PARAM_BASE).toString();
		if (baseBranch == null)
			baseBranch = getProject().getDefaultBranch();
		query = params.get(PARAM_QUERY).toString();
		
		pagingHistorySupport = new ParamPagingHistorySupport() {
			
			@Override
			public PageParameters newPageParameters(int currentPage) {
				PageParameters params = paramsOf(getProject(), baseBranch, query);
				params.add(PARAM_PAGE, currentPage+1);
				return params;
			}
			
			@Override
			public int getCurrentPage() {
				return getPageParameters().get(PARAM_PAGE).toInt(1)-1;
			}
			
		};
		
	}
	
	@Override
	protected String getRobotsMeta() {
		return "noindex,nofollow";
	}
	
	@Override
	protected void onPopState(AjaxRequestTarget target, Serializable data) {
		super.onPopState(target, data);
		query = (String) data;
		getPageParameters().set(PARAM_QUERY, query);
		target.add(searchField);
		target.add(branchesTable);
	}
	
	@Override
	protected void onBeforeRender() {
		typing = false;
		super.onBeforeRender();
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		
		add(baseChoice = new BranchSingleChoice("baseBranch", new IModel<String>() {

			@Override
			public void detach() {
			}

			@Override
			public String getObject() {
				return baseBranch;
			}

			@Override
			public void setObject(String object) {
				baseBranch = object;
			}
			
		}, new LoadableDetachableModel<List<String>>() {

			@Override
			protected List<String> load() {
				return getProject().getBranchRefs().stream()
						.map(it -> GitUtils.ref2branch(it.getName()))
						.collect(Collectors.toList());
			}
			
		}, false) {

			@Override
			protected void onInitialize() {
				super.onInitialize();
				getSettings().setAllowClear(false);
			}
			
		});
		
		baseChoice.add(new AjaxFormComponentUpdatingBehavior("change") {
			
			@Override
			protected void onUpdate(AjaxRequestTarget target) {
				setResponsePage(ProjectBranchesPage.class, paramsOf(getProject(), baseBranch, query));
			}
			
		});
		
		add(searchField = new TextField<String>("filterBranches", new IModel<String>() {

			@Override
			public void detach() {
			}

			@Override
			public String getObject() {
				return query;
			}

			@Override
			public void setObject(String object) {
				query = object;
				PageParameters params = getPageParameters();
				params.set(PARAM_QUERY, query);
				params.remove(PARAM_PAGE);
				
				String url = RequestCycle.get().urlFor(ProjectBranchesPage.class, params).toString();

				AjaxRequestTarget target = RequestCycle.get().find(AjaxRequestTarget.class).orElse(null);
				if (typing)
					replaceState(target, url, query);
				else
					pushState(target, url, query);
				
				branchesTable.setCurrentPage(0);
				target.add(branchesTable);
				
				typing = true;
			}
			
		}));

		searchField.add(new OnSearchingBehavior());
		
		add(new ModalLink("createBranch") {

			private CreateBranchBeanWithRevision helperBean = new CreateBranchBeanWithRevision();
			
			@Override
			protected void onConfigure() {
				super.onConfigure();
				
				setVisible(SecurityUtils.canCreateBranch(getProject(), Constants.R_HEADS));
			}

			@Override
			protected Component newContent(String id, ModalPanel modal) {
				Fragment fragment = new Fragment(id, "createBranchFrag", ProjectBranchesPage.this);
				Form<?> form = new Form<Void>("form");
				form.setOutputMarkupId(true);
				form.add(new FencedFeedbackPanel("feedback", form));

				helperBean.setName(null);
				helperBean.setRevision(null);
				
				BeanEditor editor;
				form.add(editor = BeanContext.edit("editor", helperBean));
				
				form.add(new AjaxButton("create") {

					@Override
					protected void onSubmit(AjaxRequestTarget target) {
				Form<?> form = getForm();
						super.onSubmit(target);
						
						String branchName = helperBean.getName();
						User user = Preconditions.checkNotNull(getLoginUser());
						if (getProject().getObjectId(GitUtils.branch2ref(branchName), false) != null) {
							editor.error(new Path(new PathNode.Named("name")), 
									MessageFormat.format(_T("Branch \"{0}\" already exists, please choose a different name"), branchName));
							target.add(form);
						} else if (getProject().getBranchProtection(branchName, user).isPreventCreation()) {
							editor.error(new Path(new PathNode.Named("name")), _T("Unable to create protected branch"));
							target.add(form);
						} else {
							RevCommit commit = getProject().getRevCommit(helperBean.getRevision(), true);
							if (!getProject().isCommitSignatureRequirementSatisfied(user, branchName, commit)) {
								editor.error(new Path(new PathNode.Named("name")), 
										_T("Valid signature required for head commit of this branch per branch protection rule"));
								target.add(form);
							} else {
								gitService.createBranch(getProject(), branchName, helperBean.getRevision());
								modal.close();
								target.add(branchesTable);
								
								getSession().success(MessageFormat.format(_T("Branch \"{0}\" created"), branchName));
							}
						}
					}

					@Override
					protected void onError(AjaxRequestTarget target) {
				Form<?> form = getForm();
						super.onError(target);
						target.add(form);
					}

				});
				form.add(new AjaxLink<Void>("cancel") {

					@Override
					public void onClick(AjaxRequestTarget target) {
						modal.close();
					}
					
				});
				form.add(new AjaxLink<Void>("close") {

					@Override
					public void onClick(AjaxRequestTarget target) {
						modal.close();
					}
					
				});
				fragment.add(form);
				return fragment;
			}
			
		});		

		List<IColumn<RefFacade, Void>> columns = new ArrayList<>();
		
		columns.add(new AbstractColumn<RefFacade, Void>(Model.of("")) {

			@Override
			public void populateItem(Item<ICellPopulator<RefFacade>> cellItem, String componentId,
					IModel<RefFacade> rowModel) {
				Fragment fragment = new Fragment(componentId, "branchFrag", ProjectBranchesPage.this);
				fragment.setRenderBodyOnly(true);
				RefFacade ref = rowModel.getObject();
				String branch = GitUtils.ref2branch(ref.getName());
				BlobIdent blobIdent;
				if (getProject().getTagRef(branch) != null)
					blobIdent = new BlobIdent(ref.getName(), null, FileMode.TREE.getBits());
				else
					blobIdent = new BlobIdent(branch, null, FileMode.TREE.getBits());
				ProjectBlobPage.State state = new ProjectBlobPage.State(blobIdent);
				AbstractLink link = new ViewStateAwarePageLink<Void>("branchLink", 
						ProjectBlobPage.class, ProjectBlobPage.paramsOf(getProject(), state));
				link.add(new Label("name", branch));
				fragment.add(link);
				
				var seenBranchTip = ref.getPeeledObj().copy();
				fragment.add(new CommitStatusLink("buildStatus", ref.getObjectId(), ref.getName()) {

					@Override
					protected Project getProject() {
						return ProjectBranchesPage.this.getProject();
					}

					@Override
					protected PullRequest getPullRequest() {
						return null;
					}

					@Override
					protected ObjectId getSeenBranchTip(String branch) {
						return seenBranchTip;
					}

				});
				
				fragment.add(new DropdownLink("workspaces") {

					@Override
					protected Component newContent(String id, FloatingPanel dropdown) {
						return new WorkspaceSpecListPanel(id) {

							@Override
							protected Project getProject() {
								return ProjectBranchesPage.this.getProject();
							}

							@Override
							protected String getBranch() {
								return branch;
							}

							@Override
							protected ObjectId getCommitId() {
								return ref.getObjectId();
							}

						};
					}

					@Override
					protected void onConfigure() {
						super.onConfigure();
						setVisible(getProject().canCreateWorkspace(SecurityUtils.getSubject())
								&& !getProject().getHierarchyWorkspaceSpecs().isEmpty());
					}

				});

				fragment.add(new WebMarkupContainer("default") {

					@Override
					protected void onConfigure() {
						super.onConfigure();
						setVisible(getProject().getDefaultBranch().equals(branch));
					}
					
				});

				boolean subscriptionActive = isSubscriptionActive();
				boolean trunk = subscriptionActive && getProject().isPullRequestTrunkBranch(branch);
				fragment.add(new WebMarkupContainer("trunk").setVisible(trunk));
				
				RevCommit lastCommit = getProject().getRevCommit(ref.getObjectId(), true);
				fragment.add(new ContributorPanel("contributor", lastCommit.getAuthorIdent(), lastCommit.getCommitterIdent()));
				
				fragment.add(new Label("message", new LoadableDetachableModel<String>() {

					@Override
					protected String load() {
						RevCommit lastCommit = getProject().getRevCommit(rowModel.getObject().getObjectId(), true);
						PageParameters params = CommitDetailPage.paramsOf(getProject(), lastCommit.name()); 
						String commitUrl = RequestCycle.get().urlFor(CommitDetailPage.class, params).toString();
						var transformed = transformReferences(lastCommit.getShortMessage(), getProject(), 
								new LinkTransformer(commitUrl));
						return Emojis.getInstance().apply(transformed);
					}
					
				}).setEscapeModelStrings(false));
								
				WebMarkupContainer actionsContainer = new WebMarkupContainer("actions");
				fragment.add(actionsContainer.setOutputMarkupId(true));

				var target = new ProjectAndBranch(getProject(), baseBranch);
				var source = new ProjectAndBranch(getProject(), branch);
				var effectiveRequest = effectiveRequestsModel.getObject().get(new BranchPair(target, source));
				WebMarkupContainer requestLink;
				if (effectiveRequest != null) {
					requestLink = new BookmarkablePageLink<Void>("effectiveRequest", 
							PullRequestActivitiesPage.class, PullRequestActivitiesPage.paramsOf(effectiveRequest)); 
					if (effectiveRequest.isOpen()) {
						requestLink.add(AttributeAppender.append("class", "btn-warning"));
						requestLink.add(AttributeAppender.append("data-tippy-content", 
								_T("A pull request is open for this change")));
					} else {
						requestLink.add(AttributeAppender.append("class", "btn-success"));
						requestLink.add(AttributeAppender.append("data-tippy-content", 
								_T("This change is squashed/rebased onto base branch via a pull request")));
					}
				} else {
					requestLink = new WebMarkupContainer("effectiveRequest");
					requestLink.setVisible(false);
				}
				actionsContainer.add(requestLink);
				
				actionsContainer.add(new ArchiveMenuLink("download", projectModel) {

					@Override
					protected String getRevision() {
						return ref.getName();
					}
					
				});
				
				actionsContainer.add(new ModalLink("delete") {

					@Override
					protected void disableLink(ComponentTag tag) {
						super.disableLink(tag);
						tag.append("class", "disabled", " ");
						if (getProject().getDefaultBranch().equals(branch)) {
							tag.put("data-tippy-content", _T("Cannot delete default branch"));
						} else if (getProject().getBranchProtection(branch, getLoginUser()).isPreventDeletion()) {
							tag.put("data-tippy-content", _T("Deletion not allowed due to branch protection rule"));
						} else {
							tag.put("data-tippy-content", _T("Cannot delete branch as it has workspaces"));
						}
					}

					@Override
					protected Component newContent(String id, ModalPanel modal) {
						Fragment fragment = new Fragment(id, "confirmDeleteBranchFrag", ProjectBranchesPage.this);
						if (!pullRequestService.queryOpen(new ProjectAndBranch(getProject(), branch)).isEmpty()) {
							Fragment bodyFrag = new Fragment("body", "openRequestsFrag", ProjectBranchesPage.this);
							String query = String.format("\"%s\" %s \"%s\" %s %s", 
									PullRequest.NAME_TARGET_BRANCH, PullRequestQuery.getRuleName(PullRequestQueryLexer.Is), 
									branch, PullRequestQuery.getRuleName(PullRequestQueryLexer.And), 
									new OpenCriteria().toString());
							PageParameters params = ProjectPullRequestsPage.paramsOf(getProject(), query, 0);
							bodyFrag.add(new ViewStateAwarePageLink<Void>("openRequests", ProjectPullRequestsPage.class, params));
							bodyFrag.add(new Label("branch", branch));
							fragment.add(bodyFrag);
						} else {
							fragment.add(new Label("body", MessageFormat.format(_T("You selected to delete branch \"{0}\""), branch)));
						}
						fragment.add(new AjaxLink<Void>("delete") {

							@Override
							public void onClick(AjaxRequestTarget target) {
								projectService.deleteBranch(getProject(), branch);
								getSession().success(MessageFormat.format(_T("Branch \"{0}\" deleted"), branch));
								if (branch.equals(baseBranch)) {
									baseBranch = getProject().getDefaultBranch();
									target.add(baseChoice);
								}
								target.add(branchesTable);
								modal.close();
							}
							
						});
						fragment.add(new AjaxLink<Void>("cancel") {

							@Override
							public void onClick(AjaxRequestTarget target) {
								modal.close();
							}
							
						});
						fragment.add(new AjaxLink<Void>("close") {

							@Override
							public void onClick(AjaxRequestTarget target) {
								modal.close();
							}
							
						});
						fragment.setOutputMarkupId(true);
						return fragment;
					}
					
					@Override
					protected void onConfigure() {
						super.onConfigure();

						Project project = getProject();
						if (SecurityUtils.canWriteCode(project)) {
							setEnabled(!project.getDefaultBranch().equals(branch) 
									&& !project.getBranchProtection(branch, getLoginUser()).isPreventDeletion()
									&& workspaceService.count(project, branch) == 0);
						} else {
							setVisible(false);
						}
						
					}

				});
				
				actionsContainer.add(new AjaxLink<Void>("makeDefault") {

					@Override
					public void onClick(AjaxRequestTarget target) {
						getProject().setDefaultBranch(branch);
						target.add(branchesTable);
					}

					@Override
					protected void onConfigure() {
						super.onConfigure();
						setVisible(SecurityUtils.canManageProject(getProject()) 
								&& !branch.equals(getProject().getDefaultBranch()));
					}
					
				});

				var toggleTrunk = new AjaxLink<Void>("toggleTrunk") {

					@Override
					public void onClick(AjaxRequestTarget target) {
						var project = getProject();
						try {
							projectService.updatePullRequestTrunkBranch(SecurityUtils.getUser(), project, branch, !trunk);
						} catch (NotAcceptableException e) {
							getSession().error(e.getMessage());
						}
						target.add(branchesTable);
					}

				};
				toggleTrunk.add(new Label("label", trunk ? _T("Unmark trunk") : _T("Mark as trunk")));
				toggleTrunk.setVisible(subscriptionActive && SecurityUtils.canManagePullRequests(getProject())
						&& !branch.equals(getProject().getDefaultBranch()));
				actionsContainer.add(toggleTrunk);

				cellItem.add(fragment);
			}

			@Override
			public String getCssClass() {
				return "branch";
			}
			
		});
		columns.add(new AbstractColumn<RefFacade, Void>(Model.of("")) {

			@Override
			public void populateItem(Item<ICellPopulator<RefFacade>> cellItem, String componentId,
					IModel<RefFacade> rowModel) {
				RefFacade ref = rowModel.getObject();
				RevCommit lastCommit = getProject().getRevCommit(ref.getObjectId(), true);
				AheadBehind ab = Preconditions.checkNotNull(aheadBehindsModel.getObject().get(lastCommit));
				cellItem.add(newAheadBehindFrag(componentId, ref, ab.getBehind(), false));
			}

			@Override
			public String getCssClass() {
				return "behind behind-ahead d-none d-lg-table-cell";
			}
			
		});
		columns.add(new AbstractColumn<RefFacade, Void>(Model.of("")) {

			@Override
			public void populateItem(Item<ICellPopulator<RefFacade>> cellItem, String componentId,
					IModel<RefFacade> rowModel) {
				RefFacade ref = rowModel.getObject();
				RevCommit lastCommit = getProject().getRevCommit(ref.getObjectId(), true);
				AheadBehind ab = Preconditions.checkNotNull(aheadBehindsModel.getObject().get(lastCommit));
				cellItem.add(newAheadBehindFrag(componentId, ref, ab.getAhead(), true));
			}

			@Override
			public String getCssClass() {
				return "ahead behind-ahead d-none d-lg-table-cell";
			}
			
		});
		
		SortableDataProvider<RefFacade, Void> dataProvider = new LoadableDetachableDataProvider<RefFacade, Void>() {

			@Override
			public Iterator<? extends RefFacade> iterator(long first, long count) {
				List<RefFacade> branches = new ArrayList<>(branchesModel.getObject().values());
				if (first + count > branches.size())
					return branches.subList((int)first, branches.size()).iterator();
				else
					return branches.subList((int)first, (int)(first+count)).iterator();
			}

			@Override
			public long calcSize() {
				return branchesModel.getObject().size();
			}

			@Override
			public IModel<RefFacade> model(RefFacade object) {
				String branch = GitUtils.ref2branch(object.getName());
				return new IModel<RefFacade>() {

					@Override
					public RefFacade getObject() {
						return branchesModel.getObject().get(branch);
					}
					
				};
			}
		};		
		
		add(branchesTable = new DefaultDataTable<RefFacade, Void>("branches", columns, dataProvider, 
				PAGE_SIZE, pagingHistorySupport) {
			
			@Override
			protected Item<RefFacade> newRowItem(String id, int index, IModel<RefFacade> model) {
				Item<RefFacade> item = super.newRowItem(id, index, model);
				item.add(AttributeAppender.append("class", "branch-item"));
				return item;
			}
			
			@Override
			protected void onBeforeRender() {
				buildService.queryStatus(getProject(), getCommitIdsToDisplay());
				getProject().cacheCommitStatuses(buildService.queryStatus(getProject(), getCommitIdsToDisplay()));
				super.onBeforeRender();
			}
			
		});
		
	}
	
	private Fragment newAheadBehindFrag(String componentId, RefFacade ref, int count, boolean ahead) {
		Fragment fragment = new Fragment(componentId, "aheadBehindFrag", ProjectBranchesPage.this);
		String branch = GitUtils.ref2branch(ref.getName());
		fragment.add(new Link<Void>("link") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setEnabled(count != 0);
			}

			@Override
			protected void onInitialize() {
				super.onInitialize();
				String countHtml = "<span class='number'>" + count + "</span>";
				add(new Label("label", MessageFormat.format(ahead? _T("{0} ahead") : _T("{0} behind"), countHtml))
						.setEscapeModelStrings(false));
			}

			@Override
			protected void onComponentTag(ComponentTag tag) {
				super.onComponentTag(tag);
				
				if (ahead)
					tag.put("data-tippy-content", MessageFormat.format(_T("{0} commits ahead of base branch"), String.valueOf(count)));
				else
					tag.put("data-tippy-content", MessageFormat.format(_T("{0} commits behind of base branch"), String.valueOf(count)));
					
				if (count == 0)
					tag.setName("span");
			}

			@Override
			public void onClick() {
				RevisionComparePage.State state = new RevisionComparePage.State();
				if (ahead) {
					state.leftSide = new ProjectAndBranch(getProject(), baseBranch);
					state.rightSide = new ProjectAndBranch(getProject(), branch);
				} else {
					state.leftSide = new ProjectAndBranch(getProject(), branch);
					state.rightSide = new ProjectAndBranch(getProject(), baseBranch);
				}
				PageParameters params = RevisionComparePage.paramsOf(getProject(), state);
				setResponsePage(RevisionComparePage.class, params);
			}
			
		});
		fragment.add(new Label("bar") {

			@Override
			protected void onComponentTag(ComponentTag tag) {
				super.onComponentTag(tag);
				
				tag.put("style", "width: " + aheadBehindWidthModel.getObject().get(count));
			}
			
		});

		ProjectAndBranch base = new ProjectAndBranch(getProject(), baseBranch);
		ProjectAndBranch compare = new ProjectAndBranch(getProject(), branch);
		ProjectAndBranch target = ahead ? base : compare;
		ProjectAndBranch source = ahead ? compare : base;

		var effectiveRequest = effectiveRequestsModel.getObject().get(new BranchPair(target, source));

		if (effectiveRequest != null) {
			var requestLink = new BookmarkablePageLink<Void>("effectiveRequest",
					PullRequestActivitiesPage.class, PullRequestActivitiesPage.paramsOf(effectiveRequest));
			requestLink.add(new Label("number", "#" + effectiveRequest.getNumber()));
			if (effectiveRequest.isOpen()) {
				requestLink.add(AttributeAppender.append("class", "open"));
				requestLink.add(AttributeAppender.append("data-tippy-content",
						_T("A pull request is open for this change")));
			} else {
				requestLink.add(AttributeAppender.append("class", "merged"));
				requestLink.add(AttributeAppender.append("data-tippy-content",
						MessageFormat.format(_T("This change is squashed/rebased onto \"{0}\" via a pull request"),
								target.getBranch())));
			}
			fragment.add(requestLink);
		} else {
			fragment.add(new WebMarkupContainer("effectiveRequest").setVisible(false));
		}

		var createRequestLink = new BookmarkablePageLink<Void>("createRequest", NewPullRequestPage.class,
				NewPullRequestPage.paramsOf(getProject(), target, source));
		var createRequestTip = MessageFormat.format(_T("Create pull request to merge \"{0}\" into \"{1}\""),
				source.getBranch(), target.getBranch());
		createRequestLink.add(AttributeAppender.append("data-tippy-content", createRequestTip));
		createRequestLink.add(AttributeAppender.append("aria-label", createRequestTip));
		createRequestLink.setVisible(count != 0 && effectiveRequest == null && getLoginUser() != null
				&& SecurityUtils.canWorkOnProject(getProject()));
		fragment.add(createRequestLink);

		return fragment;
	}
	
	private Stream<RefFacade> getBranchesToDisplay() {
		return branchesModel.getObject().values().stream()
				.skip(branchesTable.getCurrentPage() * branchesTable.getItemsPerPage())
				.limit(branchesTable.getItemsPerPage());
	}

	private List<ObjectId> getCommitIdsToDisplay() {
		return getBranchesToDisplay().map(RefFacade::getObjectId).toList();
	}
	
	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(CssHeaderItem.forReference(new ProjectBranchesResourceReference()));
	}

	@Override
	public void onDetach() {
		branchesModel.detach();
		aheadBehindsModel.detach();
		aheadBehindWidthModel.detach();
		effectiveRequestsModel.detach();
		
		super.onDetach();
	}
	
	private class OnSearchingBehavior extends OnTypingDoneBehavior implements IAjaxIndicatorAware {

		public OnSearchingBehavior() {
			super(500);
		}

		@Override
		protected void onTypingDone(AjaxRequestTarget target) {
		}

		@Override
		public String getAjaxIndicatorMarkupId() {
			return "searching-branches";
		}
		
	}

	@Override
	protected boolean isPermitted() {
		return SecurityUtils.canReadCode(getProject());
	}

	@Override
	protected Component newProjectTitle(String componentId) {
		return new Label(componentId, _T("Branches"));
	}

	@Override
	protected String getPageTitle() {
		return _T("Branches") + " - " + getProject().getPath();
	}
	
	@Override
	protected BookmarkablePageLink<Void> navToProject(String componentId, Project project) {
		if (project.isCodeManagement() && SecurityUtils.canReadCode(project)) 
			return new ViewStateAwarePageLink<Void>(componentId, ProjectBranchesPage.class, ProjectBranchesPage.paramsOf(project));
		else
			return new ViewStateAwarePageLink<Void>(componentId, ProjectOverviewPage.class, ProjectOverviewPage.paramsOf(project.getId()));
	}
	
}
