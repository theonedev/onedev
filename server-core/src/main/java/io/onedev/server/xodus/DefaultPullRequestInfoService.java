package io.onedev.server.xodus;

import static java.lang.Long.valueOf;

import java.io.File;
import java.io.ObjectStreamException;
import java.io.Serial;
import java.io.Serializable;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.eclipse.jgit.lib.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.onedev.commons.loader.ManagedSerializedForm;
import io.onedev.commons.utils.FileUtils;
import io.onedev.server.cluster.ClusterTask;
import io.onedev.server.event.Listen;
import io.onedev.server.event.project.ActiveServerChanged;
import io.onedev.server.event.project.ProjectDeleted;
import io.onedev.server.event.project.pullrequest.PullRequestChanged;
import io.onedev.server.event.project.pullrequest.PullRequestOpened;
import io.onedev.server.event.project.pullrequest.PullRequestUpdated;
import io.onedev.server.event.system.SystemStarted;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestChange;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestChangeData;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestDescriptionChangeData;
import io.onedev.server.model.support.pullrequest.changedata.PullRequestTitleChangeData;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.PullRequestChangeService;
import io.onedev.server.service.PullRequestService;
import io.onedev.server.service.PullRequestUpdateService;
import io.onedev.server.util.concurrent.BatchWorkExecutionService;
import io.onedev.server.util.concurrent.BatchWorker;
import io.onedev.server.util.concurrent.Prioritized;
import com.google.common.hash.Hashing;
import io.onedev.server.git.pullrequest.ComparisonBase;
import jetbrains.exodus.ArrayByteIterable;
import jetbrains.exodus.ByteIterable;
import jetbrains.exodus.env.Environment;
import jetbrains.exodus.env.Store;
import jetbrains.exodus.env.Transaction;

@Singleton
public class DefaultPullRequestInfoService extends AbstractEnvironmentService
		implements PullRequestInfoService, Serializable {

	private static final int INFO_VERSION = 10;
	
	private static final int BATCH_SIZE = 5000;
	
	private static final Logger logger = LoggerFactory.getLogger(DefaultPullRequestInfoService.class);
	
	private static final String DEFAULT_STORE = "default";
	
	private static final String COMMIT_TO_IDS_STORE = "commitToIds";

	private static final String ISSUE_TO_ID_STORE = "issueToIds";

	private static final String COMPARISON_BASES_STORE = "comparisonBases";

	private static final String INCREMENTAL_COMPARISON_BASES_STORE = "updateComparisonBases";
	
	private static final ByteIterable LAST_PULL_REQUEST_UPDATE_KEY = new StringByteIterable("lastPullRequestUpdate");

	private static final ByteIterable LAST_PULL_REQUEST_KEY = new StringByteIterable("lastPullRequest");

	private static final ByteIterable LAST_PULL_REQUEST_CHANGE_KEY = new StringByteIterable("lastPullRequestChange");

	private static final int UPDATE_PRIORITY = 100;

	private static final int CHECK_PRIORITY = 200;
	
	private final BatchWorkExecutionService batchWorkExecutionService;
	
	private final ProjectService projectService;
	
	private final PullRequestService pullRequestService;
	
	private final PullRequestUpdateService pullRequestUpdateService;
	
	private final PullRequestChangeService pullRequestChangeService;
	
	@Inject
	public DefaultPullRequestInfoService(ProjectService projectService, PullRequestService pullRequestService,
										 PullRequestUpdateService pullRequestUpdateService,
										 PullRequestChangeService pullRequestChangeService,
										 BatchWorkExecutionService batchWorkExecutionService) {
		this.projectService = projectService;
		this.pullRequestService = pullRequestService;
		this.pullRequestUpdateService = pullRequestUpdateService;
		this.pullRequestChangeService = pullRequestChangeService;
		this.batchWorkExecutionService = batchWorkExecutionService;
	}
	
	private static ByteIterable comparisonKey(List<ObjectId> bases, ObjectId head) {
		var hash = Hashing.sha256().newHasher();
		hash.putUnencodedChars(head.name());
		for (var id : bases)
			hash.putUnencodedChars(id.name());
		return new ArrayByteIterable(hash.hash().asBytes());
	}

	@Override
	public ComparisonBase.Cache getComparisonBaseCache(Long projectId) {
		return getComparisonBaseCache(projectId, COMPARISON_BASES_STORE);
	}

	@Override
	public ComparisonBase.Cache getIncrementalComparisonBaseCache(Long projectId) {
		return getComparisonBaseCache(projectId, INCREMENTAL_COMPARISON_BASES_STORE);
	}

	private ComparisonBase.Cache getComparisonBaseCache(Long projectId, String storeName) {
		return new ComparisonBase.Cache() {
			@Override
			public ComparisonBase get(List<ObjectId> bases, ObjectId head) {
				var env = getEnv(projectId.toString());
				var store = getStore(env, storeName);
				return env.computeInReadonlyTransaction(txn -> {
					var value = readBytes(store, txn, comparisonKey(bases, head));
					return value != null ? new ComparisonBase(ObjectId.fromRaw(value), value[20] != 0, true) : null;
				});
			}

			@Override
			public void put(List<ObjectId> bases, ObjectId head, ComparisonBase base) {
				var env = getEnv(projectId.toString());
				var store = getStore(env, storeName);
				var value = new byte[21];
				base.commit().copyRawTo(value, 0);
				value[20] = (byte) (base.clean() ? 1 : 0);
				env.executeInTransaction(txn -> store.put(txn, comparisonKey(bases, head), new ArrayByteIterable(value)));
			}
		};
	}

	public Object writeReplace() throws ObjectStreamException {
		return new ManagedSerializedForm(PullRequestInfoService.class);
	}
	
	private BatchWorker getBatchWorker(Long projectId) {
		return new BatchWorker("project-" + projectId + "-collectPullRequestInfo") {

			@Override
			public void doWorks(List<Prioritized> works) {
				// do the work batch by batch to avoid consuming too much memory
				while (collect(projectId));
			}
			
		};
	}
	
	@Listen
	public void on(ProjectDeleted event) {
		removeEnv(event.getProjectId().toString());
	}
	
	@Sessional
	protected boolean collect(Long projectId) {
		var facade = projectService.findFacadeById(projectId);
		if (facade == null)
			return false; // Project deleted while the batch was queued
		var projectPath = facade.getPath();
		logger.debug("Collecting pull request info (project: {})...", projectPath);
		
		Environment env = getEnv(projectId.toString());
		Store defaultStore = getStore(env, DEFAULT_STORE);
		Store commitToIdsStore = getStore(env, COMMIT_TO_IDS_STORE);
		Store issueToIdsStore = getStore(env, ISSUE_TO_ID_STORE);

		Long lastPullRequestUpdateId = env.computeInTransaction(txn -> readLong(defaultStore, txn, LAST_PULL_REQUEST_UPDATE_KEY, 0));
		
		List<PullRequestUpdate> unprocessedPullRequestUpdates = pullRequestUpdateService.queryAfter(
				projectId, lastPullRequestUpdateId, BATCH_SIZE);
		// Computing a synthetic base may itself need a write to this environment.
		var requests = unprocessedPullRequestUpdates.stream().map(PullRequestUpdate::getRequest).distinct()
				.filter(request -> !request.isCommitsMissing() && request.getComparisonBase() != null).toList();
		env.executeInTransaction(txn -> {
			for (var request : requests) {
				for (ObjectId commit : request.getCommits()) {
					var commitKey = new CommitByteIterable(commit);
					var pullRequestIds = readLongs(commitToIdsStore, txn, commitKey);
					pullRequestIds.add(request.getId());
					writeLongs(commitToIdsStore, txn, commitKey, pullRequestIds);
				}
			}
			if (!unprocessedPullRequestUpdates.isEmpty()) {
				var lastUpdate = unprocessedPullRequestUpdates.get(unprocessedPullRequestUpdates.size() - 1);
				defaultStore.put(txn, LAST_PULL_REQUEST_UPDATE_KEY, new LongByteIterable(lastUpdate.getId()));
			}
		});

		Long lastPullRequestId = env.computeInTransaction(txn -> readLong(defaultStore, txn, LAST_PULL_REQUEST_KEY, 0));
		
		List<PullRequest> unprocessedPullRequests = pullRequestService.queryAfter(projectId, lastPullRequestId, BATCH_SIZE);
		env.executeInTransaction(txn -> {
			PullRequest lastRequest = null;
			for (PullRequest request: unprocessedPullRequests) {
				Project project = request.getTargetProject();
				Long pullRequestId = request.getId();
				addFixedIssues(issueToIdsStore, txn, project, pullRequestId, request.getTitle());
				if (request.getDescription() != null)
					addFixedIssues(issueToIdsStore, txn, project, pullRequestId, request.getDescription());		
				lastRequest = request;
			}
			if (lastRequest != null)
				defaultStore.put(txn, LAST_PULL_REQUEST_KEY, new LongByteIterable(lastRequest.getId()));
		});
		
		Long lastChangeId = env.computeInTransaction(txn -> readLong(defaultStore, txn, LAST_PULL_REQUEST_CHANGE_KEY, 0));
		
		List<PullRequestChange> unprocessedChanges = pullRequestChangeService.queryAfter(projectId, lastChangeId, BATCH_SIZE);
		env.executeInTransaction(txn -> {
			PullRequestChange lastChange = null;
			for (PullRequestChange change: unprocessedChanges) {
				PullRequestChangeData data = change.getData();
				PullRequest request = change.getRequest();
				Project project = request.getTargetProject();
				Long pullRequestId = request.getId();
				if (data instanceof PullRequestTitleChangeData) {
					PullRequestTitleChangeData changeData = (PullRequestTitleChangeData) data;
					addFixedIssues(issueToIdsStore, txn, project, pullRequestId, changeData.getNewTitle());
				} else if (data instanceof PullRequestDescriptionChangeData) {
					PullRequestDescriptionChangeData changeData = (PullRequestDescriptionChangeData) data;
					addFixedIssues(issueToIdsStore, txn, project, pullRequestId, changeData.getNewDescription());
				}		
				lastChange = change;
			}
			if (lastChange != null)
				defaultStore.put(txn, LAST_PULL_REQUEST_CHANGE_KEY, new LongByteIterable(lastChange.getId()));
		});
		
		logger.debug("Collected pull request info (project: {})", projectPath);
		
		return unprocessedPullRequestUpdates.size() == BATCH_SIZE 
				|| unprocessedPullRequests.size() == BATCH_SIZE
				|| unprocessedChanges.size() == BATCH_SIZE;
	}
			
	private void addFixedIssues(Store issueToIdsStore, Transaction txn, Project project, Long pullRequestId, String text) {
		for (Long issueId: project.parseFixedIssueIds(text)) {
			ByteIterable issueKey = new LongByteIterable(issueId);
			Collection<Long> pullRequestIds = readLongs(issueToIdsStore, txn, issueKey);
			pullRequestIds.add(pullRequestId);
			writeLongs(issueToIdsStore, txn, issueKey, pullRequestIds);
		}
	}
		
	@Override
	public Collection<Long> getPullRequestIds(Project project, ObjectId commitId) {
		Long projectId = project.getId();
		
		return projectService.runOnActiveServer(projectId, new ClusterTask<Collection<Long>>() {

			@Serial
			private static final long serialVersionUID = 1L;

			@Override
			public Collection<Long> call() throws Exception {
				Environment env = getEnv(projectId.toString());
				Store store = getStore(env, COMMIT_TO_IDS_STORE);
				
				return env.computeInTransaction(txn -> readLongs(store, txn, new CommitByteIterable(commitId)));
			}
			
		});
	}

	@Override
	public Collection<Long> getPullRequestIds(Project project, Long issueId) {
		Long projectId = project.getId();
		
		return projectService.runOnActiveServer(projectId, new ClusterTask<Collection<Long>>() {

			@Serial
			private static final long serialVersionUID = 1L;

			@Override
			public Collection<Long> call() throws Exception {
				Environment env = getEnv(projectId.toString());
				Store store = getStore(env, ISSUE_TO_ID_STORE);
				
				return env.computeInTransaction(txn -> readLongs(store, txn, new LongByteIterable(issueId)));
			}
			
		});
	}

	@Sessional
	@Listen
	public void on(PullRequestOpened event) {
		batchWorkExecutionService.submit(getBatchWorker(event.getProject().getId()), new Prioritized(UPDATE_PRIORITY));
	}
	
	@Sessional
	@Listen
	public void on(PullRequestUpdated event) {
		batchWorkExecutionService.submit(getBatchWorker(event.getProject().getId()), new Prioritized(UPDATE_PRIORITY));
	}

	@Sessional
	@Listen
	public void on(PullRequestChanged event) {
		batchWorkExecutionService.submit(getBatchWorker(event.getProject().getId()), new Prioritized(UPDATE_PRIORITY));
	}

	@Sessional
	@Listen
	public void on(SystemStarted event) {
		var activeProjectIds = projectService.getActiveIds();
		var pullRequestProjectIds = new HashSet<Long>(pullRequestService.getTargetProjectIds());		
		for (var projectId: activeProjectIds) {
			checkVersion(getEnvDir(projectId.toString()));
			if (pullRequestProjectIds.contains(projectId))
				batchWorkExecutionService.submit(getBatchWorker(projectId), new Prioritized(CHECK_PRIORITY));
		}
	}
	
	@Listen
	public void on(ActiveServerChanged event) {
		for (var projectId: event.getProjectIds()) {
			checkVersion(getEnvDir(projectId.toString()));
			batchWorkExecutionService.submit(getBatchWorker(projectId), new Prioritized(CHECK_PRIORITY));
		}
	}
	
	@Override
	protected File getEnvDir(String envKey) {
		File infoDir = new File(projectService.getInfoDir(valueOf(envKey)), "pullRequest");
		FileUtils.createDir(infoDir);
		return infoDir;
	}

	@Override
	protected int getEnvVersion() {
		return INFO_VERSION;
	}

}
