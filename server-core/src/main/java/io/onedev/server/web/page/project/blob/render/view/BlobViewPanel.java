package io.onedev.server.web.page.project.blob.render.view;

import static io.onedev.server.web.translation.Translation._T;

import java.text.MessageFormat;

import org.jspecify.annotations.Nullable;

import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.attributes.AjaxRequestAttributes;
import org.apache.wicket.ajax.attributes.AjaxRequestAttributes.Method;
import org.apache.wicket.ajax.form.OnChangeAjaxBehavior;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.core.request.handler.IPartialPageRequestHandler;
import org.apache.wicket.markup.head.CssHeaderItem;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.CheckBox;
import org.apache.wicket.markup.html.link.ResourceLink;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.Model;
import org.apache.wicket.request.resource.ContentDisposition;

import com.google.common.base.Preconditions;

import io.onedev.commons.utils.FileUtils;
import io.onedev.server.git.Blob;
import io.onedev.server.git.BlobIdent;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.web.ajaxlistener.ConfirmLeaveListener;
import io.onedev.server.web.ajaxlistener.TrackViewStateListener;
import io.onedev.server.web.component.link.ViewStateAwareAjaxLink;
import io.onedev.server.web.page.project.blob.render.BlobRenderContext;
import io.onedev.server.web.page.project.blob.render.BlobRenderContext.Mode;
import io.onedev.server.web.resource.RawBlobResource;
import io.onedev.server.web.resource.RawBlobResourceReference;

public abstract class BlobViewPanel extends Panel {

	protected final BlobRenderContext context;
	
	public BlobViewPanel(String id, BlobRenderContext context) {
		super(id);
		
		BlobIdent blobIdent = context.getBlobIdent();
		Preconditions.checkArgument(blobIdent.revision != null 
				&& blobIdent.path != null && blobIdent.mode != null);
		
		this.context = context;
	}
	
	protected abstract boolean isEditSupported();
	
	@Nullable
	protected String getPlainName() {
		return null;
	}
	
	protected WebMarkupContainer newFormats(String id) {
		WebMarkupContainer options = new WebMarkupContainer(id);
		options.setVisible(false);
		return options;
	}
	
	protected WebMarkupContainer newExtraOptions(String id) {
		return new WebMarkupContainer(id);
	}

	private void newChangeActions(@Nullable IPartialPageRequestHandler target) {
		WebMarkupContainer changeActions = new WebMarkupContainer("changeActions");

		Project project = context.getProject();
		if (SecurityUtils.canWriteCode(project) && context.isOnBranch()) {
			User user = SecurityUtils.getAuthUser();
			String revision = context.getBlobIdent().revision;
			String path = context.getBlobIdent().path;
			var protection = project.getBranchProtection(revision, user);
			boolean reviewRequired = protection.isReviewRequiredForModification(path);
			boolean buildRequired = protection.isBuildRequiredForModification(path);
			boolean fileTooLarge = context.getProject().getBlob(context.getBlobIdent(), true).isPartial();
			boolean signatureRequiredButNoSigningKey = protection.isCommitSignatureRequiredButNoSigningKey();

			WebMarkupContainer edit = new WebMarkupContainer("edit");
			changeActions.add(edit);
			if (project.getBlob(context.getBlobIdent(), true).getLfsPointer() == null && isEditSupported()) {
				String title;
				if (reviewRequired) 
					title = _T("Review required for this change. Submit pull request instead");
				else if (buildRequired) 
					title = _T("Build required for this change. Submit pull request instead");
				else if (signatureRequiredButNoSigningKey)
					title = _T("Signature required for this change, please generate system GPG signing key first");
				else if (fileTooLarge)
					title = _T("File is too large to edit here");
				else
					title = MessageFormat.format(_T("Edit on branch {0}"), context.getBlobIdent().revision);
				
				edit.add(AttributeAppender.append("data-tippy-content", title));
				
				AjaxLink<Void> link = new ViewStateAwareAjaxLink<Void>("link", true) {

					@Override
					protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
						super.updateAjaxAttributes(attributes);
						attributes.getAjaxCallListeners().add(new ConfirmLeaveListener());
					}
					
					@Override
					public void onClick(AjaxRequestTarget target) {
						context.onModeChange(target, Mode.EDIT, null);
					}
					
				};
				if (reviewRequired || buildRequired || fileTooLarge) {
					link.add(AttributeAppender.append("class", "disabled"));
					link.setEnabled(false);
				}
				
				edit.add(link);
			} else {
				edit.add(new WebMarkupContainer("link").setVisible(false));
			}
			
			WebMarkupContainer delete = new WebMarkupContainer("delete");
			changeActions.add(delete);
			
			String title;
			if (reviewRequired) 
				title = _T("Review required for this change. Submit pull request instead");
			else if (buildRequired) 
				title = _T("Build required for this change. Submit pull request instead");
			else if (signatureRequiredButNoSigningKey)
				title = _T("Signature required for this change, please generate system GPG signing key first");
			else
				title = MessageFormat.format(_T("Delete from branch {0}"), context.getBlobIdent().revision);
			
			delete.add(AttributeAppender.append("data-tippy-content", title));
			
			AjaxLink<Void> link = new ViewStateAwareAjaxLink<Void>("link") {

				@Override
				protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
					super.updateAjaxAttributes(attributes);
					attributes.getAjaxCallListeners().add(new ConfirmLeaveListener());
				}
				
				@Override
				public void onClick(AjaxRequestTarget target) {
					context.onModeChange(target, Mode.DELETE, null);
				}

			};

			if (reviewRequired || buildRequired || signatureRequiredButNoSigningKey) {
				link.add(AttributeAppender.append("class", "disabled"));
				link.setEnabled(false);
			}
			
			delete.add(link);
			
		} else {
			changeActions.setVisible(false);
			
			WebMarkupContainer edit = new WebMarkupContainer("edit");
			edit.add(new WebMarkupContainer("link"));
			changeActions.add(edit);
			
			WebMarkupContainer delete = new WebMarkupContainer("delete");
			delete.add(new WebMarkupContainer("link"));
			changeActions.add(delete);
		}
		
		changeActions.setOutputMarkupId(true);
		
		if (target != null) {
			replace(changeActions);
			target.add(changeActions);
		} else {
			add(changeActions);
		}
	}
	
	@Override
	protected void onInitialize() {
		super.onInitialize();

		add(new Label("lines", new IModel<String>() {

			@Override
			public String getObject() {
				return context.getProject().getBlob(context.getBlobIdent(), true).getText().getLines().size() + " " + _T("lines");
			}
			
		}) {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				
				Blob blob = context.getProject().getBlob(context.getBlobIdent(), true);
				setVisible(!blob.isPartial() && blob.getLfsPointer() == null && blob.getText() != null);
			}
			
		});
		
		add(new Label("charset", new IModel<String>() {

			@Override
			public String getObject() {
				return context.getProject().getBlob(context.getBlobIdent(), true).getText().getCharset().displayName();
			}
			
		}) {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				
				Blob blob = context.getProject().getBlob(context.getBlobIdent(), true);
				setVisible(blob.getLfsPointer() == null && blob.getText() != null);
			}
			
		});
		
		long size;
		Blob blob = context.getProject().getBlob(context.getBlobIdent(), true);
		if (blob.getLfsPointer() != null)
			size = blob.getLfsPointer().getObjectSize();
		else
			size = blob.getSize();
		add(new Label("size", FileUtils.byteCountToDisplaySize(size)));
		
		add(new WebMarkupContainer("lfsHint").setVisible(blob.getLfsPointer() != null));
		
		add(newFormats("formats"));
		
		add(new ResourceLink<Void>("download", new RawBlobResourceReference(), 
				RawBlobResource.paramsOf(context.getProject(), context.getBlobIdent(), ContentDisposition.ATTACHMENT)));

		var viewPlainContainer = new WebMarkupContainer("viewPlainContainer") {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(getPlainName() != null);
			}
			
		};
		add(viewPlainContainer);
		viewPlainContainer.add(new CheckBox("viewPlain", Model.of(context.getMode() == Mode.VIEW && context.isViewPlain())).add(new OnChangeAjaxBehavior() {
			
			@Override
			protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
				super.updateAjaxAttributes(attributes);
				attributes.setMethod(Method.POST);
				attributes.getAjaxCallListeners().add(new ConfirmLeaveListener());
				attributes.getAjaxCallListeners().add(new TrackViewStateListener(true));
			}
			
			@Override
			protected void onUpdate(AjaxRequestTarget target) {
				context.onModeChange(target, Mode.VIEW, !context.isViewPlain(), null);
			}
			
		}));
		viewPlainContainer.add(new Label("plainName", Model.of(getPlainName())));

		var blameContainer = new WebMarkupContainer("blameContainer") {
			
			@Override
			protected void onConfigure() {
				super.onConfigure();
				var blob = context.getProject().getBlob(context.getBlobIdent(), true);
				setVisible(blob.getLfsPointer() == null && blob.getText() != null);
			}
			
		};
		add(blameContainer);
		blameContainer.add(new CheckBox("blame", Model.of(context.getMode() == Mode.BLAME)).add(new OnChangeAjaxBehavior() {
			
			@Override
			protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
				super.updateAjaxAttributes(attributes);
				attributes.setMethod(Method.POST);
				attributes.getAjaxCallListeners().add(new ConfirmLeaveListener());
				attributes.getAjaxCallListeners().add(new TrackViewStateListener(true));
			}
			
			@Override
			protected void onUpdate(AjaxRequestTarget target) {
				if (context.getMode() == Mode.BLAME)
					context.onModeChange(target, Mode.VIEW, null);
				else
					context.onModeChange(target, Mode.BLAME, null);
			}
			
		}));
		
		add(newExtraOptions("extraOptions"));
		newChangeActions(null);
		
		add(new Label("fileTooLarge", new IModel<String>() {

			@Override
			public String getObject() {
				var text = context.getProject().getBlob(context.getBlobIdent(), true).getText();
				return "Displaying first " + text.getLines().size()
						+ " lines as file is too large";
			}
			
		}) {

			@Override
			protected void onConfigure() {
				super.onConfigure();
				var blob = context.getProject().getBlob(context.getBlobIdent(), true);
				setVisible(blob.getText() != null && blob.isPartial());
			}
			
		});
		
		setOutputMarkupId(true);
	}
	
	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		response.render(CssHeaderItem.forReference(new BlobViewCssResourceReference()));
	}

	public BlobRenderContext getContext() {
		return context;
	}
	
}
