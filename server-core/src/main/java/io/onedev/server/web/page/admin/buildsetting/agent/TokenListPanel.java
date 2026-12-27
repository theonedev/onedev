package io.onedev.server.web.page.admin.buildsetting.agent;

import static io.onedev.server.web.translation.Translation._T;

import jakarta.inject.Inject;

import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.attributes.AjaxRequestAttributes;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.panel.GenericPanel;
import org.apache.wicket.model.LoadableDetachableModel;

import io.onedev.server.model.AgentToken;
import io.onedev.server.service.AgentTokenService;
import io.onedev.server.service.AuditService;
import io.onedev.server.web.ajaxlistener.ConfirmClickListener;

public class TokenListPanel extends GenericPanel<Integer> {

	@Inject
	private AgentTokenService tokenService;

	@Inject
	private AuditService auditService;

	public TokenListPanel(String id) {
		super(id);
		setModel(LoadableDetachableModel.of(() -> tokenService.queryUnused().size()));
		setOutputMarkupId(true);
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();

		var newToken = new AgentTokenPanel("newToken");
		add(newToken);
		add(new AjaxLink<Void>("addNew") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				var token = new AgentToken();
				newToken.reveal(token.generate());
				tokenService.createOrUpdate(token);
				auditService.audit(null, "created agent token", null, null);
				TokenListPanel.this.getModel().detach();
				target.add(TokenListPanel.this);
			}

		});

		var deleteAll = new AjaxLink<Void>("deleteAll") {

			@Override
			protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
				super.updateAjaxAttributes(attributes);
				attributes.getAjaxCallListeners().add(new ConfirmClickListener(_T("Do you really want to delete unused tokens?")));
			}

			@Override
			public void onClick(AjaxRequestTarget target) {
				tokenService.deleteUnused();
				auditService.audit(null, "deleted unused agent tokens", null, null);
				TokenListPanel.this.getModel().detach();
				target.add(TokenListPanel.this);
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(TokenListPanel.this.getModelObject() != 0);
			}

		};
		deleteAll.add(new Label("unusedCount", getModel()));
		add(deleteAll);
	}

}
