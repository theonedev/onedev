package io.onedev.server.web.page.admin.buildsetting.jobsecret;

import static io.onedev.server.web.translation.Translation._T;

import org.apache.wicket.Component;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.request.mapper.parameter.PageParameters;

import io.onedev.server.web.component.jobsecret.JobSecretsPanel;
import io.onedev.server.web.page.admin.AdministrationPage;

public class GlobalJobSecretsPage extends AdministrationPage {

	public GlobalJobSecretsPage(PageParameters params) {
		super(params);
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		add(new JobSecretsPanel("jobSecrets", null));
	}

	@Override
	protected Component newTopbarTitle(String componentId) {
		return new Label(componentId, _T("Job Secrets"));
	}

}
