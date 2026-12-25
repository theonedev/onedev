package io.onedev.server.web.page.project.pullrequests.detail.activities;

import com.google.common.collect.Sets;
import io.onedev.server.model.PullRequest;
import io.onedev.server.web.behavior.ChangeObserver;
import io.onedev.server.web.component.link.ViewStateAwarePageLink;
import io.onedev.server.web.page.project.pullrequests.detail.changes.PullRequestChangesPage;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.LoadableDetachableModel;
import org.apache.wicket.request.mapper.parameter.PageParameters;

import java.util.Collection;
import java.util.Date;

public class SinceChangesLink extends ViewStateAwarePageLink<Void> {

	private final IModel<PullRequest> requestModel;
	
	private final Date sinceDate;
	
	private final IModel<Integer> previousUpdate = new LoadableDetachableModel<>() {

		@Override
		protected Integer load() {
			return getPullRequest().getUpdateNumberBefore(sinceDate);
		}

	};

	public SinceChangesLink(String id, IModel<PullRequest> requestModel, Date sinceDate) {
		super(id, PullRequestChangesPage.class);
		this.requestModel = requestModel;
		this.sinceDate = sinceDate;
	}

	@Override
	public PageParameters getPageParameters() {
		PullRequest request = getPullRequest();
		return PullRequestChangesPage.paramsOf(request, previousUpdate.getObject(), request.getUpdates().size());
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();

		add(new ChangeObserver() {

			@Override
			public Collection<String> findObservables() {
				return Sets.newHashSet(PullRequest.getChangeObservable(getPullRequest().getId()));
			}

		});
		
		setOutputMarkupPlaceholderTag(true);
	}
	
	private PullRequest getPullRequest() {
		return requestModel.getObject();
	}

	@Override
	protected void onConfigure() {
		super.onConfigure();
		setVisible(previousUpdate.getObject() < getPullRequest().getUpdates().size());
	}

	@Override
	protected void onDetach() {
		requestModel.detach();
		previousUpdate.detach();
		
		super.onDetach();
	}

}
