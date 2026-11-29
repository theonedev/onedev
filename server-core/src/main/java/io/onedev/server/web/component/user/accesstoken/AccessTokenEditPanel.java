package io.onedev.server.web.component.user.accesstoken;

import io.onedev.server.data.migration.VersionedXmlDoc;
import io.onedev.server.model.AccessToken;
import io.onedev.server.model.AccessTokenAuthorization;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.service.*;
import io.onedev.server.util.Path;
import io.onedev.server.util.PathNode;
import io.onedev.server.web.editable.BeanContext;
import io.onedev.server.web.page.user.UserPage;
import jakarta.inject.Inject;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.ajax.markup.html.form.AjaxButton;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.html.panel.Panel;
import org.jspecify.annotations.Nullable;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.HashSet;

import static io.onedev.server.web.translation.Translation._T;

abstract class AccessTokenEditPanel extends Panel {

	@Inject
	private ProjectService projectService;

	@Inject
	private TransactionService transactionService;

	@Inject
	private AccessTokenService accessTokenService;

	@Inject
	private AccessTokenAuthorizationService accessTokenAuthorizationService;

	@Inject
	private AuditService auditService;

	@Inject
	private RoleService roleService;

	private String oldAuditContent;
	
	public AccessTokenEditPanel(String id) {
		super(id);
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		
		Form<?> form = new Form<Void>("form");

		var token = getToken();
		var bean = AccessTokenEditBean.of(token);

		if (!token.isNew())
			oldAuditContent = VersionedXmlDoc.fromBean(bean).toXML();
		
		var editor = BeanContext.edit("editor", bean);
		form.add(editor);
			
		form.add(new AjaxButton("save") {

			@Override
			protected void onSubmit(AjaxRequestTarget target) {
				super.onSubmit(target);
				var token = getToken();

				var projectPaths = new HashSet<String>();
				var authorizations = new ArrayList<AccessTokenAuthorization>();
				for (var authorizationBean : bean.getAuthorizations()) {
					if (!projectPaths.add(authorizationBean.getProjectPath())) {
						editor.error(new Path(new PathNode.Named("authorizations")), MessageFormat.format(_T("Duplicate authorizations found: {0}"), authorizationBean.getProjectPath()));
						target.add(AccessTokenEditPanel.this);
						return;
					}
					var project = projectService.findByPath(authorizationBean.getProjectPath());
					authorizationBean.getRoleNames().forEach(it -> {
						var authorization = new AccessTokenAuthorization();
						authorization.setProject(project);
						authorization.setRole(roleService.find(it));
						authorization.setToken(token);
						authorizations.add(authorization);
					});
				}
				token.setDescription(bean.getDescription());
				token.setHasOwnerPermissions(bean.isHasOwnerPermissions());
				token.setExpireDate(bean.getExpireDate());

				var value = transactionService.call(() -> {
					var newValue = token.isNew() ? token.generate() : null;
					accessTokenService.createOrUpdate(token);
					accessTokenAuthorizationService.syncAuthorizations(token, authorizations);
					if (getPage() instanceof UserPage) {
						var newAuditContent = VersionedXmlDoc.fromBean(bean).toXML();
						var verb = oldAuditContent != null ? "changed" : "created";
						auditService.audit(null, verb + " access token in account \"" + token.getOwner().getName() + "\"", oldAuditContent, newAuditContent);
						oldAuditContent = newAuditContent;
					}
					return newValue;
				});
				onSaved(target, token.getId(), value);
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
				onCancelled(target);
			}
			
		});
		add(form);
		
		setOutputMarkupId(true);
	}

	protected abstract AccessToken getToken();
	
	protected abstract void onSaved(AjaxRequestTarget target, Long tokenId, @Nullable String newValue);
	
	protected abstract void onCancelled(AjaxRequestTarget target);
}
