package io.onedev.server.web.component.issue.branch;

import static io.onedev.server.web.translation.Translation._T;

import java.util.List;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.wicket.AttributeModifier;
import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.ajax.markup.html.form.AjaxButton;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.feedback.FencedFeedbackPanel;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.head.OnDomReadyHeaderItem;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.html.form.TextField;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.Model;
import org.eclipse.jgit.lib.ObjectId;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.model.Issue;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.IssueService;
import io.onedev.server.service.SettingService;
import io.onedev.server.web.behavior.AbstractPostAjaxBehavior;
import io.onedev.server.web.component.modal.ModalPanel;
import io.onedev.server.web.component.revision.RevisionPicker;

public abstract class CreateIssueBranchPanel extends Panel {

	@Inject
	private IssueService issueService;

	@Inject
	private SettingService settingService;

	private final IModel<Issue> issueModel;

	private final ModalPanel modal;

	private final String title;

	private String baseRevision;

	public CreateIssueBranchPanel(String id, ModalPanel modal, IModel<Issue> issueModel, String title) {
		super(id, issueModel);
		this.modal = modal;
		this.issueModel = issueModel;
		this.title = title;
	}

	public static boolean canCreateBranch(Issue issue) {
		return SecurityUtils.canCreateBranch(issue.getProject(), issue.getBranchName(null));
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();

		var issue = issueModel.getObject();
		var form = new Form<Void>("form");
		add(form.setOutputMarkupId(true));
		form.add(new Label("title", title));
		form.add(new FencedFeedbackPanel("feedback", form));
		form.add(new Label("prefix", issue.getBranchName(null)));
		var suffix = new TextField<>("suffix", Model.of(""));
		suffix.add(AttributeModifier.replace("placeholder",
				() -> suffix.isEnabled() ? _T("Optional suffix") : _T("Suggesting...")));
		suffix.add(validatable -> {
			if (!issueModel.getObject().isValidBranchSuffix(validatable.getValue()))
				validatable.error(source -> _T("Invalid branch suffix. Use a name without spaces or slashes, such as fix-login-error"));
		});
		suffix.add(AttributeAppender.append("class", () -> suffix.hasErrorMessage() ? "is-invalid" : ""));
		form.add(suffix);
		form.add(new FencedFeedbackPanel("suffixFeedback", suffix));

		baseRevision = issue.getBranchBaseRevision();
		var initialRevision = baseRevision;
		form.add(new RevisionPicker("revision", issueModel.map(Issue::getProject), baseRevision) {

			@Override
			protected String getSuggestedCommit() {
				return initialRevision != null && ObjectId.isId(initialRevision) ? initialRevision : null;
			}

			@Override
			protected void onSelect(AjaxRequestTarget target, String revision) {
				baseRevision = revision;
			}

		});

		var create = new AjaxButton("create") {

			@Override
			protected void onSubmit(AjaxRequestTarget target) {
				if (baseRevision == null) {
					form.error(_T("Please choose revision to create branch from"));
					target.add(form);
					return;
				}
				String branch;
				try {
					branch = issueService.ensureBranch(SecurityUtils.getSubject(), issueModel.getObject(),
							baseRevision, StringUtils.defaultString(suffix.getModelObject()));
				} catch (ExplicitException | UnauthorizedException e) {
					form.error(e.getMessage());
					target.add(form);
					return;
				}
				modal.close();
				onBranchCreated(target, branch);
			}

			@Override
			protected void onError(AjaxRequestTarget target) {
				target.add(form);
			}

		};
		form.add(create);

		if (settingService.getAiSetting().getLiteModelSetting() != null) {
			suffix.setEnabled(false);
			create.setEnabled(false);
			form.add(new AbstractPostAjaxBehavior() {

				@Override
				public void renderHead(Component component, IHeaderResponse response) {
					super.renderHead(component, response);
					response.render(OnDomReadyHeaderItem.forScript(getCallbackScript()));
				}

				@Override
				protected void respond(AjaxRequestTarget target) {
					suffix.setModelObject(issueService.suggestBranchSuffix(issueModel.getObject()));
					suffix.setEnabled(true);
					create.setEnabled(true);
					form.remove(this);
					target.add(form);
				}

			});
		} else {
			suffix.setModelObject(issueService.suggestBranchSuffix(issue));
		}

		for (var linkId : List.of("close", "cancel")) {
			form.add(new AjaxLink<Void>(linkId) {

				@Override
				public void onClick(AjaxRequestTarget target) {
					modal.close();
				}

			});
		}
	}

	protected abstract void onBranchCreated(AjaxRequestTarget target, String branch);

}
