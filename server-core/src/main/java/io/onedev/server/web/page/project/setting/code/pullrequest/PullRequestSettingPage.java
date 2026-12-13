package io.onedev.server.web.page.project.setting.code.pullrequest;

import static io.onedev.server.web.translation.Translation._T;

import org.apache.wicket.Component;
import org.apache.wicket.Session;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.html.link.BookmarkablePageLink;
import org.apache.wicket.request.mapper.parameter.PageParameters;

import io.onedev.server.data.migration.VersionedXmlDoc;
import io.onedev.server.model.Project;
import io.onedev.server.model.support.pullrequest.ProjectPullRequestSetting;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.web.component.link.ViewStateAwarePageLink;
import io.onedev.server.web.editable.BeanContext;
import io.onedev.server.web.page.project.ProjectPage;
import io.onedev.server.web.page.project.overview.ProjectOverviewPage;
import io.onedev.server.web.page.project.setting.ProjectSettingPage;

public class PullRequestSettingPage extends ProjectSettingPage {

	public PullRequestSettingPage(PageParameters params) {
		super(params);
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		
		var context = new BeanContext(ProjectPullRequestSetting.class);
		var model = context.wrapAsSelfUpdating(() -> getProject().getPullRequestSetting());
		var editor = context.renderForEdit("editor", model);
		var oldAuditContent = VersionedXmlDoc.fromBean(editor.getPropertyValues()).toXML();
		Form<?> form = new Form<Void>("form") {

			@Override
			protected void onSubmit() {
				super.onSubmit();
				var newAuditContent = VersionedXmlDoc.fromBean(editor.getPropertyValues()).toXML();
				projectService.update(getProject());
				auditService.audit(getProject(), "changed pull request settings", oldAuditContent, newAuditContent);
				setResponsePage(PullRequestSettingPage.class, PullRequestSettingPage.paramsOf(getProject()));
				Session.get().success(_T("Pull request settings updated"));
			}
			
		};
		form.add(editor);
		
		add(form);
	}

	@Override
	protected Component newProjectTitle(String componentId) {
		return new Label(componentId, "<span class='text-truncate'>" + _T("Pull Request Settings") + "</span>").setEscapeModelStrings(false);
	}

	@Override
	protected BookmarkablePageLink<Void> navToProject(String componentId, Project project) {
		if (SecurityUtils.canManageProject(project)) 
			return new ViewStateAwarePageLink<Void>(componentId, PullRequestSettingPage.class, paramsOf(project.getId()));
		else 
			return new ViewStateAwarePageLink<Void>(componentId, ProjectOverviewPage.class, ProjectPage.paramsOf(project.getId()));
	}
	
}
