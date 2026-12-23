package io.onedev.server.web.component.codecomment;

import io.onedev.server.ai.ChatTool;
import io.onedev.server.ai.ChatToolAware;
import io.onedev.server.ai.ToolUtils;
import io.onedev.server.ai.tools.codecomment.GetCodeComment;
import io.onedev.server.ai.tools.codecomment.GetCodeCommentReplies;
import io.onedev.server.attachment.AttachmentSupport;
import io.onedev.server.attachment.ProjectAttachmentSupport;
import io.onedev.server.data.migration.VersionedXmlDoc;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.model.Workspace;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.AuditService;
import io.onedev.server.service.CodeCommentReplyService;
import io.onedev.server.service.CodeCommentService;
import io.onedev.server.service.UrlService;
import io.onedev.server.util.DateUtils;
import io.onedev.server.web.ajaxlistener.ConfirmClickListener;
import io.onedev.server.web.ajaxlistener.ConfirmLeaveListener;
import io.onedev.server.web.behavior.ChangeObserver;
import io.onedev.server.web.component.RepeatingView;
import io.onedev.server.web.component.comment.CommentInput;
import io.onedev.server.web.component.floating.FloatingPanel;
import io.onedev.server.web.component.link.DropdownLink;
import io.onedev.server.web.component.link.copytoclipboard.CopyToClipboardLink;
import io.onedev.server.web.component.markdown.ContentQuoted;
import io.onedev.server.web.component.markdown.MarkdownEditor;
import io.onedev.server.web.component.markdown.MarkdownViewer;
import io.onedev.server.web.component.markdown.SuggestionSupport;
import io.onedev.server.web.component.user.ident.Mode;
import io.onedev.server.web.component.user.ident.UserIdentPanel;
import io.onedev.server.web.component.workspace.speclist.WorkspaceSpecListPanel;
import io.onedev.server.web.page.base.BasePage;
import io.onedev.server.xodus.VisitInfoService;
import jakarta.inject.Inject;
import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.attributes.AjaxRequestAttributes;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.ajax.markup.html.form.AjaxButton;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.core.request.handler.IPartialPageRequestHandler;
import org.apache.wicket.event.Broadcast;
import org.apache.wicket.event.IEvent;
import org.apache.wicket.feedback.FencedFeedbackPanel;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.head.JavaScriptHeaderItem;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.html.panel.Fragment;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.LoadableDetachableModel;
import org.apache.wicket.model.Model;
import org.apache.wicket.request.cycle.IRequestCycleListener;
import org.apache.wicket.request.cycle.RequestCycle;
import org.apache.wicket.util.visit.IVisitor;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Set;

import static io.onedev.server.web.translation.Translation._T;
import static java.util.Objects.requireNonNull;

public abstract class CodeCommentPanel extends Panel implements ChatToolAware {

	@Inject
	private CodeCommentService commentService;

	@Inject
	private CodeCommentReplyService replyService;

	@Inject
	private TransactionService transactionService;

	@Inject
	private VisitInfoService visitInfoService;

	@Inject
	private AuditService auditService;

	@Inject
	private UrlService urlService;

	private final Long commentId;

	private RepeatingView repliesView;

	// Publishing a draft changes its date, so keep the date we actually rendered.
	private Date lastReplyDate;
	
	public CodeCommentPanel(String id, Long commentId) {
		super(id);
		this.commentId = commentId;
	}

	public Long getCommentId() {
		return commentId;
	}

	public CodeComment getComment() {
		return commentService.load(commentId);
	}

	private WebMarkupContainer newCommentOrReplyContainer() {
		WebMarkupContainer viewFragment = new Fragment("comment", "commentOrReplyViewFrag", this);
		viewFragment.setOutputMarkupId(true);
		
		viewFragment.add(AttributeAppender.append("class", new LoadableDetachableModel<String>() {

			@Override
			protected String load() {
				var comment = getComment();
				if (!comment.getUser().equals(SecurityUtils.getAuthUser()) && !comment.isVisitedAfter(getComment().getCreateDate()))
					return "new";
				else
					return "";
			}
			
		}));
		
		viewFragment.add(new UserIdentPanel("userAvatar", getComment().getUser(), Mode.AVATAR));
		viewFragment.add(new Label("userName", getComment().getUser().getDisplayName()));
		viewFragment.add(new Label("action", "commented"));
		viewFragment.add(new Label("date", DateUtils.formatAge(getComment().getCreateDate()))
				.add(new AttributeAppender("data-tippy-content", DateUtils.formatDateTime(getComment().getCreateDate()))));
		viewFragment.add(new WebMarkupContainer("draft").setVisible(getComment().isDraft()));

		viewFragment.add(new MarkdownViewer("content", new IModel<>() {

            @Override
            public String getObject() {
                return getComment().getContent();
            }

            @Override
            public void setObject(String object) {
                CodeComment comment = getComment();
                comment.setContent(object);
                commentService.update(comment);
            }

        }, null) {

			@Override
			protected SuggestionSupport getSuggestionSupport() {
				return CodeCommentPanel.this.getSuggestionSupport();
			}

		});
		
		viewFragment.add(new WebMarkupContainer("anchor").setVisible(false));
		viewFragment.add(new AjaxLink<Void>("edit") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				Fragment editFragment = new Fragment(viewFragment.getId(), "commentOrReplyEditFrag", CodeCommentPanel.this);
				
				Form<?> form = new Form<Void>("form");
				form.setOutputMarkupId(true);
				
				CommentInput contentInput = new CommentInput("content", Model.of(getComment().getContent()), true) {

					@Override
					protected AttachmentSupport getAttachmentSupport() {
						return new ProjectAttachmentSupport(getComment().getProject(), getComment().getUUID(), 
								SecurityUtils.canManageCodeComments(getProject()));
					}

					@Override
					protected String getAutosaveKey() {
						return "code-comment:" + getComment().getId() + ":content";
					}

					@Override
					protected SuggestionSupport getSuggestionSupport() {
						return CodeCommentPanel.this.getSuggestionSupport();
					}

					@Override
					protected Project getProject() {
						return getComment().getProject();
					}

					@Override
					protected List<User> getParticipants() {
						return getComment().getParticipants();
					}
					
				};
				form.add(contentInput);
				contentInput.setRequired(true);
				contentInput.setLabel(Model.of(_T("Comment")));
				
				FencedFeedbackPanel feedback = new FencedFeedbackPanel("feedback", form); 
				feedback.setOutputMarkupPlaceholderTag(true);
				form.add(feedback);
				
				form.add(new AjaxLink<Void>("cancel") {

					@Override
					protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
						super.updateAjaxAttributes(attributes);
						attributes.getAjaxCallListeners().add(new ConfirmLeaveListener(form));
					}
					
					@Override
					public void onClick(AjaxRequestTarget target) {
						WebMarkupContainer commentOrReplyContainer = newCommentOrReplyContainer();
						editFragment.replaceWith(commentOrReplyContainer);
						target.add(commentOrReplyContainer);
					}
					
				});
				
				form.add(new WebMarkupContainer("saveDraft").setVisible(false));
				form.add(new AjaxButton("save") {

					@Override
					protected void onError(AjaxRequestTarget target) {
						super.onError(target);
						target.add(feedback);
					}

					@Override
					protected void onSubmit(AjaxRequestTarget target) {
						super.onSubmit(target);

						String content = contentInput.getModelObject();
						if (content.length() > CodeComment.MAX_CONTENT_LEN) {
							error(_T("Comment too long"));
							target.add(feedback);
						} else {
							CodeComment comment = getComment();
							
							comment.setContent(contentInput.getModelObject());
							WebMarkupContainer commentOrReplyContainer = newCommentOrReplyContainer();
							editFragment.replaceWith(commentOrReplyContainer);
							target.add(commentOrReplyContainer);
							onSaveComment(target, comment);
						}
					}

				}.add(AttributeAppender.append("class", "dirty-aware")));
				
				editFragment.add(form);
				editFragment.setOutputMarkupId(true);
				viewFragment.replaceWith(editFragment);
				target.add(editFragment);
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(SecurityUtils.canModifyOrDelete(getComment()));
			}
		});

		viewFragment.add(new AjaxLink<Void>("quote") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				send(getPage(), Broadcast.BREADTH, new ContentQuoted(target, getComment().getContent()));
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(SecurityUtils.getAuthUser() != null && SecurityUtils.canWorkOnProject(getComment().getProject()));
			}

		});
		
		viewFragment.add(new WebMarkupContainer("delete").setVisible(false));
		
		return viewFragment;
	}
	
	private WebMarkupContainer newActionsContainer() {
		WebMarkupContainer actionsContainer = new Fragment("actions", "actionsFrag", this) {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(SecurityUtils.getAuthUser() != null && SecurityUtils.canWorkOnProject(getComment().getProject()));
			}
			
		};
		actionsContainer.setOutputMarkupId(true);
		actionsContainer.add(new AjaxLink<Void>("reply") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				onAddReply(target);
			}
			
		});
		actionsContainer.add(new AjaxLink<Void>("resolve") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				changeStatus(target, true);
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(!getComment().isResolved() && SecurityUtils.canChangeStatus(getComment()));
			}
			
		});
		actionsContainer.add(new AjaxLink<Void>("unresolve") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				changeStatus(target, false);
			}
			
			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(getComment().isResolved() && SecurityUtils.canChangeStatus(getComment()));
			}
			
		});
		actionsContainer.add(newWorkspacesLink());
		actionsContainer.add(new AjaxLink<Void>("delete") {

			@Override
			protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
				super.updateAjaxAttributes(attributes);
				attributes.getAjaxCallListeners().add(new ConfirmClickListener(_T("Do you really want to delete this code comment?")));
			}

			@Override
			public void onClick(AjaxRequestTarget target) {
				var comment = getComment();
				var draftsChanged = comment.isDraft() || comment.getReplies().stream().anyMatch(CodeCommentReply::isDraft);
				transactionService.run(() -> {
					onDeleteComment(target, comment);
					var oldAuditContent = VersionedXmlDoc.fromBean(comment).toXML();
					auditService.audit(comment.getProject(), "deleted code comment on file \"" + comment.getMark().getPath() + "\"", oldAuditContent, null);
					commentService.delete(comment);
				});
				if (draftsChanged)
					CodeCommentDraftsChanged.send(target);
			}

			protected void onConfigure() {
				super.onConfigure();
				setVisible(SecurityUtils.canModifyOrDelete(getComment()));
			}
		});

		return actionsContainer;
	}

	private Component newWorkspacesLink() {
		var link = new DropdownLink("workspaces") {

			@Override
			protected Component newContent(String id, FloatingPanel dropdown) {
				return new WorkspaceSpecListPanel(id) {

					@Override
					protected CodeComment getCodeComment() {
						return getComment();
					}

					@Override
					protected Project getProject() {
						return requireNonNull(getCodeComment()).getProject();
					}

					@Override
					protected String getBranch() {
						return null;
					}

					@Override
					protected ObjectId getCommitId() {
						return requireNonNull(getCodeComment()).getMark().getCommitId();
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
				var comment = getComment();
				var project = comment.getProject();
				setVisible(comment.getCompareContext().getPullRequest() == null
						&& !project.getHierarchyWorkspaceSpecs().isEmpty()
						&& project.canCreateWorkspace(SecurityUtils.getSubject()));
			}
		};
		link.add(new Label("count", (IModel<Integer>) () -> getComment().getWorkspaces().size()));
		return link;
	}
	
	private WebMarkupContainer newMessagesContainer() {
		var messages = new WebMarkupContainer("messages");
		messages.setOutputMarkupId(true);
		repliesView = new RepeatingView("replies");
		var comment = getComment();
		lastReplyDate = comment.getCreateDate();
		for (var reply : comment.getVisibleReplies(SecurityUtils.getAuthUser()))
			addReply(reply);
		messages.add(newCommentOrReplyContainer(), repliesView);
		return messages;
	}

	private ReplyFragment addReply(CodeCommentReply reply) {
		var fragment = new ReplyFragment(reply.getId());
		repliesView.add(fragment);
		lastReplyDate = reply.getDate();
		return fragment;
	}

	private void updateComment(IPartialPageRequestHandler handler) {
		var comment = getComment();
		handler.addChildren(getParent(), CodeCommentStatusPanel.class);
		var draft = get("messages:comment:draft");
		if (draft != null && draft.isVisible() && !comment.isDraft())
			handler.add(get("messages:comment").replaceWith(newCommentOrReplyContainer()));

		var previousDate = lastReplyDate;
		for (var reply : comment.getVisibleReplies(SecurityUtils.getAuthUser())) {
			if (reply.getDate().after(previousDate)) {
				// Replace a published draft unless the user is still editing it.
				var existing = repliesView.get(reply.getId().toString());
				if (existing != null && !(existing instanceof ReplyFragment))
					continue;
				removeReply(handler, reply.getId());
				var fragment = addReply(reply);
				handler.prependJavaScript("$('#%s').append(\"<div id='%s'></div>\");"
						.formatted(repliesView.getParent().getMarkupId(), fragment.getMarkupId()));
				handler.add(fragment);
			}
		}

		// The reply form replaces the actions while composing.
		if (get("actions:resolve") != null && get("actions").isVisibleInHierarchy())
			handler.add(get("actions"));
	}

	private void removeReply(IPartialPageRequestHandler target, Long replyId) {
		var fragment = repliesView.get(replyId.toString());
		if (fragment != null) {
			target.prependJavaScript("$('#%s').remove();".formatted(fragment.getMarkupId()));
			fragment.remove();
		}
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();

		add(newMessagesContainer(), newActionsContainer());
		add(new ChangeObserver() {

			@Override
			protected Collection<String> findObservables() {
				return Set.of(CodeComment.getChangeObservable(commentId),
						Workspace.getCodeCommentWorkspacesChangeObservable(commentId));
			}

			@Override
			public void onObservableChanged(IPartialPageRequestHandler handler, Collection<String> changedObservables) {
				updateComment(handler);
			}
		});

		RequestCycle.get().getListeners().add(new IRequestCycleListener() {

			@Override
			public void onEndRequest(RequestCycle cycle) {
				if (SecurityUtils.getAuthUser() != null)
					visitInfoService.visitCodeComment(SecurityUtils.getAuthUser(), getComment());
			}

		});
		
		setOutputMarkupId(true);
	}

	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(JavaScriptHeaderItem.forReference(new CodeCommentResourceReference()));
	}
	
	@Nullable
	protected abstract SuggestionSupport getSuggestionSupport();

	@Override
	public void onEvent(IEvent<?> event) {
		super.onEvent(event);
		if (event.getPayload() instanceof ContentQuoted contentQuoted) {
			if (visitChildren(MarkdownEditor.class, (IVisitor<MarkdownEditor, MarkdownEditor>) (object, visit) -> visit.stop(object)) == null) {
				onAddReply(contentQuoted.getHandler());
			}
		} else if (event.getPayload() instanceof CodeCommentDraftsChanged changed) {
			for (var draft : changed.getDeletedDrafts()) {
				if (draft.replyId() != null && draft.commentId().equals(commentId))
					removeReply(changed.getHandler(), draft.replyId());
			}
		}
	}
	
	private void changeStatus(AjaxRequestTarget target, boolean resolved) {
		commentService.changeStatus(getComment(), SecurityUtils.getAuthUser(), resolved);
		notifyCommentChange(target);
	}

	private void notifyCommentChange(AjaxRequestTarget target) {
		((BasePage) getPage()).notifyObservableChange(target, CodeComment.getChangeObservable(commentId));
	}

	private void onAddReply(IPartialPageRequestHandler handler) {
		Fragment editFragment = new Fragment("actions", "commentOrReplyEditFrag", CodeCommentPanel.this);
		
		CommentInput contentInput = new CommentInput("content", Model.of(""), true) {

			@Override
			protected AttachmentSupport getAttachmentSupport() {
				return new ProjectAttachmentSupport(getProject(), getComment().getUUID(),
						SecurityUtils.canManageCodeComments(getProject()));
			}

			@Override
			protected String getAutosaveKey() {
				return "code-comment:" + getComment().getId() + ":new-reply";
			}

			@Override
			protected SuggestionSupport getSuggestionSupport() {
				return CodeCommentPanel.this.getSuggestionSupport();
			}

			@Override
			protected Project getProject() {
				return getComment().getProject();
			}

			@Override
			protected List<User> getParticipants() {
				return getComment().getParticipants();
			}

		};
		contentInput.setRequired(true);
		contentInput.setLabel(Model.of(_T("Content")));

		var form = new NewCodeCommentForm("form", contentInput, getComment()) {

			@Override
			protected void onSave(AjaxRequestTarget target, boolean draft) {
				CodeCommentReply reply = new CodeCommentReply();
				reply.setComment(getComment());
				reply.setDate(new Date());
				reply.setUser(SecurityUtils.getAuthUser());
				reply.setContent(contentInput.getModelObject());
				reply.setDraft(draft);
				replyService.create(reply);

				editFragment.replaceWith(newActionsContainer());
				notifyCommentChange(target);
			}

			@Override
			protected void onCancel(AjaxRequestTarget target) {
				WebMarkupContainer actionsContainer = newActionsContainer();
				editFragment.replaceWith(actionsContainer);
				target.add(actionsContainer);
			}

		};
		editFragment.add(form);
		editFragment.add(AttributeAppender.append("class", "activity"));
		
		editFragment.setOutputMarkupId(true);
		get("actions").replaceWith(editFragment);
		handler.add(editFragment);
	}
	
	protected abstract void onDeleteComment(AjaxRequestTarget target, CodeComment comment);
	
	protected abstract void onSaveComment(AjaxRequestTarget target, CodeComment comment);

	@Override
	public List<ChatTool> getChatTools() {
		return ToolUtils.wrapForChat(List.of(
				new GetCodeComment(requireNonNull(commentId)),
				new GetCodeCommentReplies(requireNonNull(commentId))));
	}
	
	private class ReplyFragment extends Fragment {

		private final Long replyId;

		ReplyFragment(Long replyId) {
			super(replyId.toString(), "commentOrReplyViewFrag", CodeCommentPanel.this);
			this.replyId = replyId;
			var reply = getReply();
			if (!reply.getUser().equals(SecurityUtils.getAuthUser()) && !getComment().isVisitedAfter(reply.getDate()))
				add(AttributeAppender.append("class", "new"));
			setOutputMarkupId(true);
			setMarkupId(reply.getAnchor());
			add(AttributeAppender.append("name", reply.getAnchor()));
			
			add(new UserIdentPanel("userAvatar", reply.getUser(), Mode.AVATAR));
			add(new Label("userName", reply.getUser().getDisplayName()));
			add(new Label("action", "replied"));
			add(new Label("date", DateUtils.formatAge(reply.getDate()))
					.add(new AttributeAppender("data-tippy-content", DateUtils.formatDateTime(reply.getDate()))));
			add(new WebMarkupContainer("draft").setVisible(reply.isDraft()));

			add(new CopyToClipboardLink("anchor",
					Model.of(urlService.urlFor(reply, true)),
					_T("Copy permanent link")));
			
			add(new MarkdownViewer("content", new IModel<>() {

                @Override
                public String getObject() {
                    return getReply().getContent();
                }

                @Override
                public void setObject(String object) {
                    CodeCommentReply reply = getReply();
                    reply.setContent(object);
                    replyService.update(reply);
                }

            }, null) {
				
				@Override
				protected SuggestionSupport getSuggestionSupport() {
					return CodeCommentPanel.this.getSuggestionSupport();
				}
				
			});			
			
			add(new AjaxLink<Void>("edit") {

				@Override
				public void onClick(AjaxRequestTarget target) {
					Fragment editFragment = new Fragment(ReplyFragment.this.getId(),
							"commentOrReplyEditFrag", CodeCommentPanel.this);
					
					Form<?> form = new Form<Void>("form");
					CommentInput contentInput = new CommentInput("content", Model.of(getReply().getContent()), true) {

						@Override
						protected SuggestionSupport getSuggestionSupport() {
							return CodeCommentPanel.this.getSuggestionSupport();
						}

						@Override
						protected String getAutosaveKey() {
							return "code-comment-reply:" + getReply().getId();
						}

						@Override
						protected AttachmentSupport getAttachmentSupport() {
							return new ProjectAttachmentSupport(getProject(), getComment().getUUID(), 
									SecurityUtils.canManageCodeComments(getProject()));
						}

						@Override
						protected Project getProject() {
							return getComment().getProject();
						}

						@Override
						protected List<User> getParticipants() {
							return getComment().getParticipants();
						}

					};
					contentInput.setRequired(true);
					contentInput.setLabel(Model.of(_T("Content")));
					form.add(contentInput);
					
					FencedFeedbackPanel feedback = new FencedFeedbackPanel("feedback", form); 
					feedback.setOutputMarkupPlaceholderTag(true);
					form.add(feedback);
					
					form.add(new AjaxLink<Void>("cancel") {

						@Override
						protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
							super.updateAjaxAttributes(attributes);
							attributes.getAjaxCallListeners().add(new ConfirmLeaveListener(form));
						}
						
						@Override
						public void onClick(AjaxRequestTarget target) {
							var replyFragment = new ReplyFragment(replyId);
							editFragment.replaceWith(replyFragment);
							target.add(replyFragment);
						}
						
					});
					
					form.add(new WebMarkupContainer("saveDraft").setVisible(false));
					form.add(new AjaxButton("save") {

						@Override
						protected void onError(AjaxRequestTarget target) {
							super.onError(target);
							target.add(feedback);
						}

						@Override
						protected void onSubmit(AjaxRequestTarget target) {
							super.onSubmit(target);
							
							String content = contentInput.getModelObject();
							if (content.length() > CodeCommentReply.MAX_CONTENT_LEN) {
								error("Comment too long");
								target.add(feedback);
							} else {
								CodeCommentReply reply = getReply();
								reply.setContent(content);
								replyService.update(reply);

								var replyFragment = new ReplyFragment(replyId);
								editFragment.replaceWith(replyFragment);
								target.add(replyFragment);
							}
						}

					});
					
					editFragment.add(form);
					editFragment.setOutputMarkupId(true);
					editFragment.add(AttributeAppender.append("class", "reply"));
					
					ReplyFragment.this.replaceWith(editFragment);
					target.add(editFragment);
				}

				@Override
				protected void onConfigure() {
					super.onConfigure();
					setVisible(SecurityUtils.canModifyOrDelete(getReply()));
				}
			});

			add(new AjaxLink<Void>("quote") {

				@Override
				public void onClick(AjaxRequestTarget target) {
					send(getPage(), Broadcast.BREADTH, new ContentQuoted(target, getReply().getContent()));
				}

				@Override
				protected void onConfigure() {
					super.onConfigure();
					setVisible(SecurityUtils.getAuthUser() != null && SecurityUtils.canWorkOnProject(getComment().getProject()));
				}

			});
			
			add(new AjaxLink<Void>("delete") {

				@Override
				protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
					super.updateAjaxAttributes(attributes);
					attributes.getAjaxCallListeners().add(new ConfirmClickListener(_T("Do you really want to delete this reply?")));
				}

				@Override
				public void onClick(AjaxRequestTarget target) {
					var reply = getReply();
					replyService.delete(reply);
					removeReply(target, replyId);
					if (reply.isDraft())
						CodeCommentDraftsChanged.send(target);
				}

				@Override
				protected void onConfigure() {
					super.onConfigure();
					setVisible(SecurityUtils.canModifyOrDelete(getReply()));
				}
			});
			
			add(AttributeAppender.append("class", "reply"));
		}

		private CodeCommentReply getReply() {
			return replyService.load(replyId);
		}
	}

}
