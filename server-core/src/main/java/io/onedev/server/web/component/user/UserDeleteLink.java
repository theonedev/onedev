package io.onedev.server.web.component.user;

import static io.onedev.server.web.translation.Translation._T;

import org.apache.wicket.RestartResponseException;
import org.apache.wicket.markup.html.link.Link;
import org.apache.wicket.request.flow.RedirectToUrlException;

import io.onedev.server.OneDev;
import io.onedev.server.data.migration.VersionedXmlDoc;
import io.onedev.server.service.AuditService;
import io.onedev.server.service.UserService;
import io.onedev.server.model.User;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.web.WebSession;
import io.onedev.server.web.page.admin.usermanagement.UserListPage;
import io.onedev.server.web.util.ConfirmClickModifier;

public abstract class UserDeleteLink extends Link<Void> {

	public UserDeleteLink(String id) {
		super(id);
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		
		add(new ConfirmClickModifier(_T("Do you really want to remove this account?")));		
	}

	@Override
	public void onClick() {
		var userService = OneDev.getInstance(UserService.class);
		var auditService = OneDev.getInstance(AuditService.class);
		var user = getUser();
		var deletingSelf = user.equals(SecurityUtils.getAuthUser());
		var userName = user.getName();
		var oldAuditContent = VersionedXmlDoc.fromBean(user).toXML();
		userService.delete(user);
		auditService.audit(null, "deleted account \"" + userName + "\"", oldAuditContent, null);

		var session = WebSession.get();
		if (deletingSelf) {
			session.logout();
			session.success("Account removed");
			throw new RestartResponseException(getApplication().getHomePage());
		} else {
			session.success("Account removed");
			String redirectUrlAfterDelete = session.getRedirectUrlAfterDelete(User.class);
			if (redirectUrlAfterDelete != null)
				throw new RedirectToUrlException(redirectUrlAfterDelete);
			else
				setResponsePage(UserListPage.class);
		}
	}

	protected abstract User getUser();
	
}
