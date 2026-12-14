package io.onedev.server.web.page.project.setting.build;

import static io.onedev.server.web.translation.Translation._T;

import org.apache.wicket.Component;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.request.mapper.parameter.PageParameters;

import io.onedev.server.web.component.jobsecret.JobSecretsPanel;

public class JobSecretsPage extends ProjectBuildSettingPage {

	public JobSecretsPage(PageParameters params) {
		super(params);
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		add(new JobSecretsPanel("jobSecrets", projectModel));
	}

	@Override
	protected Component newProjectTitle(String componentId) {
		return new Label(componentId, _T("Job Secrets"));
	}

}
