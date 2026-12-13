package io.onedev.server.web.page.project.blob;

import io.onedev.server.OneDev;
import io.onedev.server.git.exception.BlobEditException;
import io.onedev.server.service.SettingService;
import io.onedev.server.model.Project;
import io.onedev.server.web.behavior.ReferenceInputBehavior;
import io.onedev.server.web.component.dropzonefield.DropzoneField;
import io.onedev.server.web.upload.FileUpload;
import io.onedev.server.web.upload.UploadService;

import static io.onedev.server.web.translation.Translation._T;

import org.apache.commons.lang3.StringUtils;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.ajax.markup.html.form.AjaxButton;
import org.apache.wicket.feedback.FencedFeedbackPanel;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.html.form.TextArea;
import org.apache.wicket.markup.html.form.TextField;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.Model;
import org.apache.wicket.model.PropertyModel;
import org.apache.wicket.util.lang.Bytes;
import org.eclipse.jgit.lib.ObjectId;

public abstract class BlobUploadPanel extends Panel {
	
	private String directory;
	
	private String commitMessage;
	
	private String uploadId;
	
	public BlobUploadPanel(String id, String defaultDirectory) {
		super(id);
		directory = defaultDirectory;
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		
		int maxUploadFileSize = OneDev.getInstance(SettingService.class)
				.getPerformanceSetting().getMaxUploadFileSize();
		
		Form<?> form = new Form<Void>("form");
		form.setMultiPart(true);
		form.setFileMaxSize(Bytes.megabytes(maxUploadFileSize));
		add(form);
		
		form.add(new AjaxLink<Void>("close") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				onCancel(target);
			}
			
		});
		
		FencedFeedbackPanel feedback = new FencedFeedbackPanel("feedback", form);
		feedback.setOutputMarkupPlaceholderTag(true);
		form.add(feedback);
		
		DropzoneField dropzone = new DropzoneField(
				"files", 
				new PropertyModel<String>(this, "uploadId"), 
				null, 0, maxUploadFileSize);
		dropzone.setRequired(true).setLabel(Model.of(_T("File")));
		form.add(dropzone);
		
		form.add(new AjaxButton("upload") {

			@Override
			protected void onSubmit(AjaxRequestTarget target) {
				super.onSubmit(target);

				String commitMessage = BlobUploadPanel.this.commitMessage;
				if (StringUtils.isBlank(commitMessage))
					commitMessage = _T("Add files via upload");
				
				var upload = getUploadService().getUpload(uploadId);
				ObjectId commitId;
				try {
					commitId = uploadFiles(upload, directory, commitMessage);
				} catch (BlobEditException e) {
					form.error(e.getMessage());
					target.add(feedback);
					return;
				}
				upload.clear();
				onCommitted(target, commitId);
			}

			@Override
			protected void onError(AjaxRequestTarget target) {
				super.onError(target);
				target.add(feedback);
			}
			
		});
		
		form.add(new TextField<String>("directory", new PropertyModel<String>(this, "directory")));
		
		ReferenceInputBehavior behavior = new ReferenceInputBehavior() {
			
			@Override
			protected Project getProject() {
				return BlobUploadPanel.this.getProject();
			}
			
		};
		form.add(new TextArea<String>("commitMessage", 
				new PropertyModel<String>(this, "commitMessage")).add(behavior));
		
		form.add(new AjaxLink<Void>("cancel") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				onCancel(target);
			}
			
		});
	}
	
	private UploadService getUploadService() {
		return OneDev.getInstance(UploadService.class);
	}

	protected abstract Project getProject();

	protected abstract ObjectId uploadFiles(FileUpload upload, String directory, String commitMessage);

	public abstract void onCommitted(AjaxRequestTarget target, ObjectId commitId);
	
	public abstract void onCancel(AjaxRequestTarget target);
	
}
