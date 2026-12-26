package io.onedev.server.web.page.project.pullrequests.detail.operationdlg;

import static io.onedev.server.web.translation.Translation._T;

import com.google.common.collect.Lists;
import io.onedev.server.attachment.AttachmentSupport;
import io.onedev.server.attachment.ProjectAttachmentSupport;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.User;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.PullRequestUpdateService;
import io.onedev.server.web.component.comment.CommentInput;
import io.onedev.server.web.component.modal.ModalPanel;
import io.onedev.server.web.page.project.pullrequests.detail.changes.PullRequestChangesPage;
import jakarta.inject.Inject;
import org.apache.wicket.AttributeModifier;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.behavior.Behavior;
import org.apache.wicket.model.PropertyModel;
import org.apache.wicket.request.cycle.RequestCycle;
import org.jspecify.annotations.Nullable;
import org.unbescape.html.HtmlEscape;

import java.util.List;

public abstract class CommentableOperationPanel extends OperationPanel {

	@Inject
	private PullRequestUpdateService pullRequestUpdateService;

	private Long latestUpdateId;

	private String comment;
	
	public CommentableOperationPanel(String componentId, ModalPanel modal, Long latestUpdateId) {
		super(componentId, modal);
		this.latestUpdateId = latestUpdateId;
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		
		getForm().add(new CommentInput("comment", new PropertyModel<>(this, "comment"), false) {

			@Override
			protected Project getProject() {
				return getLatestUpdate().getRequest().getTargetProject();
			}
			
			@Override
			protected AttachmentSupport getAttachmentSupport() {
				return new ProjectAttachmentSupport(getProject(), getLatestUpdate().getRequest().getUUID(), 
						SecurityUtils.canManagePullRequests(getProject()));
			}

			@Override
			protected List<User> getParticipants() {
				return getLatestUpdate().getRequest().getParticipants();
			}
			
			@Override
			protected List<Behavior> getInputBehaviors() {
				return Lists.newArrayList(AttributeModifier.replace("placeholder", _T("Leave an optional note")));
			}
			
		});
	}

	protected final PullRequestUpdate getLatestUpdate() {
		return pullRequestUpdateService.load(latestUpdateId);
	}

	protected boolean requiresLatestUpdate() {
		return true;
	}

	@Override
	protected void onSubmit(AjaxRequestTarget target) {
		if (requiresLatestUpdate()) {
			var previous = getLatestUpdate();
			var request = previous.getRequest();
			var latest = request.getLatestUpdate();
			if (!previous.equals(latest)) {
				var updates = request.getSortedUpdates();
				var params = PullRequestChangesPage.paramsOf(request, updates.indexOf(previous) + 1, updates.size());
				var url = RequestCycle.get().urlFor(PullRequestChangesPage.class, params);
				getForm().warn(String.format("There are <a href='%s'>new commits</a> in this pull request",
						HtmlEscape.escapeHtml5(url.toString())));
				target.add(getForm());
				latestUpdateId = latest.getId();
				return;
			}
		}
		super.onSubmit(target);
	}

	@Nullable
	protected final String getComment() {
		return comment;
	}

}
