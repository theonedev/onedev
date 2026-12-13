package io.onedev.server.web.component.job;

import static io.onedev.server.web.translation.Translation._T;

import java.io.Serializable;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.markup.html.basic.Label;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;

import com.google.common.base.Preconditions;
import com.google.common.collect.Lists;
import com.google.common.collect.Sets;

import io.onedev.server.buildspec.BuildSpec;
import io.onedev.server.buildspec.job.Job;
import io.onedev.server.buildspec.param.ParamUtils;
import io.onedev.server.buildspec.param.spec.ParamSpec;
import io.onedev.server.git.GitUtils;
import io.onedev.server.git.service.GitService;
import io.onedev.server.git.service.RefFacade;
import io.onedev.server.job.JobAuthorizationContext;
import io.onedev.server.job.JobAuthorizationContextAware;
import io.onedev.server.job.JobService;
import io.onedev.server.model.Build;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.util.ComponentHierarchical;
import io.onedev.server.util.HierarchicalContext;
import io.onedev.server.util.ProjectScopedBranch;
import io.onedev.server.util.ProjectScopedCommit;
import io.onedev.server.web.component.modal.message.MessageModal;
import io.onedev.server.web.page.project.builds.detail.BuildDefaultPage;
import io.onedev.server.xodus.CommitInfoService;

public abstract class RunJobLink extends AjaxLink<Void> implements JobAuthorizationContextAware {

	@Inject
	private CommitInfoService commitInfoService;

	@Inject
	private JobService jobService;

	@Inject
	private GitService gitService;

	private final String refName;
	
	private final ObjectId commitId;
	
	private final String jobName;
	
	public RunJobLink(String componentId, ObjectId commitId, String jobName, @Nullable String refName) {
		super(componentId);
		
		this.commitId = commitId;
		this.jobName = jobName;
		this.refName = refName;
	}
	
	protected abstract Project getProject();
	
	@Nullable
	protected abstract PullRequest getPullRequest();

	protected @Nullable Set<ProjectScopedBranch> getContributingBranches(@Nullable PullRequest request) {
		return request != null ? request.getContributingBranchesForCommit(commitId) : null;
	}

	@Nullable
	protected abstract ObjectId getSeenBranchTip(String branch);

	private boolean isBranchUpdated(Collection<String> refNames) {
		for (var refName : refNames) {
			var branch = GitUtils.ref2branch(refName);
			if (branch == null)
				continue;
			var seenBranchTip = getSeenBranchTip(branch);
			if (seenBranchTip != null) {
				var branchRef = gitService.getRef(getProject(), refName);
				if (branchRef == null || !seenBranchTip.equals(branchRef.getPeeledObj()))
					return true;
			}
		}
		return false;
	}

	private void warnBranchUpdated() {
		getSession().warn(_T("Branch is updated. Please refresh the page and resubmit the job"));
	}
	
	@Override
	public void onClick(AjaxRequestTarget target) {
		HierarchicalContext.push(new HierarchicalContext(new ComponentHierarchical(this)));
		try {
			BuildSpec buildSpec = Preconditions.checkNotNull(getProject().getBuildSpec(commitId));

			Collection<ObjectId> descendants = commitInfoService
					.getDescendants(getProject().getId(), Sets.newHashSet(commitId));
			descendants.add(commitId);

			List<RefFacade> branchRefs = getProject().getBranchRefs();

			List<String> refNames;

			if (refName != null) {
				refNames = Lists.newArrayList(refName);
			} else if (getPullRequest() != null) {
				refNames = Lists.newArrayList(getPullRequest().getBuildRef());
			} else {
				refNames = branchRefs.stream()
						.filter(it -> descendants.contains(it.getPeeledObj()))
						.map(RefFacade::getName)
						.collect(Collectors.toList());
				for (var tagRef : getProject().getTagRefs()) {
					if (tagRef.getPeeledObj().equals(commitId))
						refNames.add(tagRef.getName());
				}
			}

			if (!refNames.isEmpty()) {
				Job job = Preconditions.checkNotNull(buildSpec.getJobMap().get(jobName));
				if (refNames.size() > 1 || !job.getParamSpecs().isEmpty()) {
					Serializable paramBean;
					try {
						paramBean = ParamUtils.defineBeanClass(job.getParamSpecs())
								.getDeclaredConstructor().newInstance();
					} catch (InstantiationException | IllegalAccessException | IllegalArgumentException
							 | InvocationTargetException | NoSuchMethodException | SecurityException e) {
						throw new RuntimeException(e);
					}

					new BuildOptionModalPanel(target, refNames, paramBean) {

						@Override
						public JobAuthorizationContext getJobAuthorizationContext() {
							// The modal is attached to the page root, outside this link's hierarchy.
							return RunJobLink.this.getJobAuthorizationContext();
						}

						@Override
						protected void onSave(AjaxRequestTarget target, Collection<String> selectedRefNames,
											  Serializable populatedParamBean) {
							if (isBranchUpdated(selectedRefNames)) {
								warnBranchUpdated();
								close();
								return;
							}
							Map<String, List<String>> paramMap = ParamUtils.getParamMap(
									job, populatedParamBean, job.getParamSpecMap().keySet());
							List<Build> builds = new ArrayList<>();
							for (String refName : selectedRefNames)
								builds.add(submit(paramMap, refName));
							if (builds.size() == 1)
								setResponsePage(BuildDefaultPage.class, BuildDefaultPage.paramsOf(builds.iterator().next()));
							else
								close();
								
							var user = SecurityUtils.getUser();
							for (var build: builds) {
								if (build.isFinished())
									jobService.resubmit(user, build, _T("Rebuild manually"));
							}
						}

						@Override
						protected ProjectScopedCommit getProjectScopedCommit() {
							return new ProjectScopedCommit(getProject(), commitId);
						}

						@Override
						public List<String> getInputNames() {
							return new ArrayList<>(job.getParamSpecMap().keySet());
						}

						@Override
						public ParamSpec getInputSpec(String paramName) {
							return Preconditions.checkNotNull(job.getParamSpecMap().get(paramName));
						}

					};
				} else {
					if (isBranchUpdated(refNames)) {
						warnBranchUpdated();
						return;
					}
					Build build = submit(new HashMap<>(), refNames.iterator().next());
					setResponsePage(BuildDefaultPage.class, BuildDefaultPage.paramsOf(build));
					if (build.isFinished())
						jobService.resubmit(SecurityUtils.getUser(), build, _T("Rebuild manually"));
				}
			} else {
				new MessageModal(target) {

					@Override
					protected Component newMessageContent(String componentId) {
						return new Label(componentId, _T("No refs to build on behalf of"));
					}

				};
			}
		} finally {
			HierarchicalContext.pop();
		}
	}

	private Build submit(Map<String, List<String>> paramMap, String refName) {
		var request = getPullRequest();
		return jobService.submit(SecurityUtils.getUser(), getProject(), commitId, jobName, paramMap,
				refName, request, getContributingBranches(request), null, _T("Submitted manually"));
	}

	@Override
	protected void onConfigure() {
		super.onConfigure();
		setVisible(SecurityUtils.canRunJob(getProject(), jobName));
	}

	@Override
	public JobAuthorizationContext getJobAuthorizationContext() {
		return new JobAuthorizationContext(getProject(), commitId, getContributingBranches(getPullRequest()));
	}
	
}
