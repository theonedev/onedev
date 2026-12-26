package io.onedev.server.git.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.Serial;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.shiro.authz.Permission;
import org.apache.shiro.subject.Subject;
import org.bouncycastle.openpgp.PGPSecretKeyRing;
import org.eclipse.jgit.dircache.DirCacheEditor.PathEdit;
import org.eclipse.jgit.dircache.DirCacheEntry;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.junit.jupiter.api.Test;

import com.google.common.collect.Maps;
import com.google.common.collect.Sets;

import io.onedev.commons.loader.AppLoader;
import io.onedev.commons.utils.ExceptionUtils;
import io.onedev.server.cluster.ClusterService;
import io.onedev.server.cluster.ClusterTask;
import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.event.project.RefUpdated;
import io.onedev.server.exception.NotFoundException;
import io.onedev.server.git.AbstractGitTest;
import io.onedev.server.git.Blob;
import io.onedev.server.git.BlobContent;
import io.onedev.server.git.BlobEdits;
import io.onedev.server.git.ComparisonBase;
import io.onedev.server.git.GitUtils;
import io.onedev.server.git.Submodule;
import io.onedev.server.git.exception.BlobEditException;
import io.onedev.server.git.exception.NotTreeException;
import io.onedev.server.git.exception.ObjectAlreadyExistsException;
import io.onedev.server.git.exception.ObsoleteCommitException;
import io.onedev.server.git.hook.GitPreReceiveChecker;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.model.support.CompareContext;
import io.onedev.server.model.User;
import io.onedev.server.model.support.administration.GpgSetting;
import io.onedev.server.model.support.code.BranchProtection;
import io.onedev.server.persistence.SessionService;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.BuildService;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.UserService;
import io.onedev.server.service.impl.DefaultProjectService;
import io.onedev.server.xodus.PullRequestInfoService;

public class DefaultGitServiceTest extends AbstractGitTest {

	private GitService gitService;

	private ProjectService projectService;

	private ListenerRegistry listenerRegistry;
	
	@Override
	protected void setup() {
		super.setup();
		projectService = mock(DefaultProjectService.class);
		when(projectService.runOnActiveServer(any(), any())).thenAnswer(invocation -> invocation.getArgument(1, ClusterTask.class).call());
		when(projectService.getRepository(any())).thenReturn(git.getRepository());
		
		var settingService = mock(SettingService.class);
		when(settingService.getGpgSetting()).thenReturn(new GpgSetting() {

			@Serial
			private static final long serialVersionUID = 1L;

			@Override
			public PGPSecretKeyRing getSigningKey() {
				return null;
			}
			
		});
		
		var sessionService = mock(SessionService.class);
		var clusterService = mock(ClusterService.class);
		listenerRegistry = mock(ListenerRegistry.class);
		
		gitService = new DefaultGitService(projectService, settingService, sessionService, 
				clusterService, listenerRegistry);
	}

	private Subject setupBranchChecks(GitPreReceiveChecker... checkers) throws IllegalAccessException {
		var subject = mock(Subject.class);
		when(subject.getPrincipal()).thenReturn(SecurityUtils.asUserPrincipal(1L));
		when(subject.isPermitted(any(Permission.class))).thenReturn(true);
		var author = mock(User.class);
		when(author.asPerson()).thenReturn(user);
		var users = mock(UserService.class);
		when(users.get(1L)).thenReturn(author);
		when(AppLoader.getInstance(UserService.class)).thenReturn(users);
		when(AppLoader.getInstance(GitService.class)).thenReturn(gitService);
		var builds = mock(BuildService.class);
		when(AppLoader.getInstance(BuildService.class)).thenReturn(builds);
		when(projectService.getGitDir(any())).thenReturn(git.getRepository().getDirectory());
		FieldUtils.writeField(projectService, "gitService", gitService, true);
		FieldUtils.writeField(projectService, "preReceiveCheckers", Set.of(checkers), true);
		when(projectService.checkBranchUpdate(any(), any(), any(), any(), any(), any())).thenCallRealMethod();
		return subject;
	}

	@Test
	void reopensIncrementalCommentAfterAnotherForcePush() throws Exception {
		var info = mock(PullRequestInfoService.class);
		when(info.getIncrementalComparisonBaseCache(1L)).thenReturn(mock(ComparisonBase.Cache.class));
		FieldUtils.writeField(gitService, "pullRequestInfoService", info, true);
		when(AppLoader.getInstance(GitService.class)).thenReturn(gitService);
		when(AppLoader.getInstance(ProjectService.class)).thenReturn(projectService);
		var project = new Project();
		project.setId(1L);
		when(projectService.load(1L)).thenReturn(project);
		var request = new PullRequest();
		request.setId(1L);
		request.setTargetProject(project);
		request.setTargetBranch("main");

		var base = ObjectId.fromString(addFileAndCommit("base", "base", "Base"));
		var reviewed = ObjectId.fromString(addFileAndCommit("feature", "reviewed", "Feature"));
		addUpdate(request, base, reviewed);
		git.checkout().setName(base.name()).call();
		var target = ObjectId.fromString(addFileAndCommit("target", "unrelated", "Advance main"));
		project.cacheObjectId("refs/heads/main", target);
		addFileAndCommit("feature", "reviewed", "Rebase feature");
		var head = ObjectId.fromString(addFileAndCommit("fix", "fix", "Address feedback"));
		addUpdate(request, target, head);

		var context = new CompareContext();
		context.setOldCommitHash(reviewed.name());
		context.setNewCommitHash(head.name());
		var comment = new CodeComment();
		comment.setRequest(request);
		comment.setCompareContext(context);
		// The target has already incorporated the fix by the time this comparison is opened.
		project.cacheObjectId("refs/heads/main", head);
		var left = comment.getEffectiveComparisonBase();
		assertTrue(left.synthetic());
		assertEquals(List.of("fix"), List.copyOf(GitUtils.getChangedFiles(git.getRepository(), left.commit(), head)));

		git.checkout().setName(target.name()).call();
		addUpdate(request, target, ObjectId.fromString(addFileAndCommit("other", "other", "Replace branch")));
		assertEquals(left, comment.getEffectiveComparisonBase());
		assertEquals(reviewed, context.getOldCommitId());
	}

	private void addUpdate(PullRequest request, ObjectId target, ObjectId head) {
		var update = new PullRequestUpdate();
		update.setId(request.getUpdates().size() + 1L);
		update.setRequest(request);
		update.recordTarget(target);
		update.setHeadCommitHash(head.name());
		request.getUpdates().add(update);
	}

	@Test
	public void testCheckedDeletionRejectedBeforeRefUpdate() throws Exception {
		var project = new Project();
		var ref = "refs/heads/main";
		var tip = ObjectId.fromString(addFileAndCommit("file.txt", "content", "initial"));
		project.cacheObjectId(ref, tip);
		var subject = setupBranchChecks((repo, submitter, name, oldId, newId) -> {
			assertEquals(ref, name);
			assertEquals(tip, oldId);
			assertEquals(tip, gitService.resolve(repo, name, true));
			assertNull(gitService.getBlob(repo, newId, "file.txt"));
			return "Deletion rejected";
		});

		var edits = new BlobEdits(Set.of("file.txt"), Map.of());
		var error = assertThrows(BlobEditException.class, () ->
				gitService.commit(subject, project, edits, ref, tip, "Delete file"));
		assertEquals("Deletion rejected", error.getMessage());
		assertEquals(tip, git.getRepository().resolve(ref));
		assertEquals(tip, project.getObjectId(ref, true));
		verifyNoInteractions(listenerRegistry);
	}

	@Test
	public void testCheckedInitialCommit() throws Exception {
		var subject = setupBranchChecks();
		var project = new Project();
		var protection = new BranchProtection();
		protection.setBranches("main");
		protection.setPreventCreation(false);
		protection.getJobNames().add("build");
		project.getBranchProtections().add(protection);
		var ref = "refs/heads/main";
		var edits = new BlobEdits(Set.of(), Map.of("docs/file.txt",
				new BlobContent(new byte[0], FileMode.REGULAR_FILE.getBits())));
		var error = assertThrows(BlobEditException.class, () ->
				gitService.commit(subject, project, edits, ref, ObjectId.zeroId(), "Add file"));
		assertTrue(error.getMessage().contains("Build required"));

		protection.getJobNames().clear();
		protection.setDisallowedFileTypes(List.of("txt"));
		error = assertThrows(BlobEditException.class, () ->
				gitService.commit(subject, project, edits, ref, ObjectId.zeroId(), "Add file"));
		assertTrue(error.getMessage().contains("disallowed file type"));
		assertNull(git.getRepository().resolve(ref));
		verifyNoInteractions(listenerRegistry);

		protection.setDisallowedFileTypes(List.of());
		var commit = gitService.commit(subject, project, edits, ref, ObjectId.zeroId(), "Add file");
		assertEquals(commit, git.getRepository().resolve(ref));
		assertEquals(user.getEmailAddress(), git.getRepository().parseCommit(commit).getAuthorIdent().getEmailAddress());
		verify(listenerRegistry).post(any(RefUpdated.class));
	}

	@Test
	public void testCheckedUploadValidatesMessageBeforeAddingFiles() throws Exception {
		var subject = setupBranchChecks();
		var project = new Project();
		var protection = new BranchProtection();
		protection.setBranches("main");
		protection.setMaxCommitMessageLineLength(10);
		project.getBranchProtections().add(protection);
		var ref = "refs/heads/main";
		var tip = ObjectId.fromString(addFileAndCommit("README.md", "hello", "initial"));
		var content = new BlobContent(new byte[0], FileMode.REGULAR_FILE.getBits());
		var edits = new BlobEdits(Set.of(), Map.of("docs/a.txt", content, "docs/b.txt", content));

		var error = assertThrows(BlobEditException.class, () ->
				gitService.commit(subject, project, edits, ref, tip, "Add files via upload"));
		assertTrue(error.getMessage().contains("Length exceeds 10"));
		assertEquals(tip, git.getRepository().resolve(ref));
		verifyNoInteractions(listenerRegistry);

		var commit = gitService.commit(subject, project, edits, ref, tip, "Add files");
		assertEquals(commit, git.getRepository().resolve(ref));
		assertEquals(edits.getNewBlobs().keySet(), Set.copyOf(project.getChangedFiles(tip, commit)));
		verify(listenerRegistry).post(any(RefUpdated.class));
	}

	@Test
	public void testCheckedCommitPreservesConcurrentUpdate() throws Exception {
		var project = new Project();
		var ref = "refs/heads/main";
		var tip = ObjectId.fromString(addFileAndCommit("file.txt", "old", "initial"));
		var subject = setupBranchChecks((repo, submitter, name, oldId, newId) -> {
			addFileAndCommit("other.txt", "content", "concurrent");
			return null;
		});
		var edits = new BlobEdits(Set.of("file.txt"), Map.of("file.txt",
				new BlobContent("new".getBytes(), FileMode.REGULAR_FILE.getBits())));
		var error = assertThrows(ObsoleteCommitException.class, () ->
				gitService.commit(subject, project, edits, ref, tip, "Edit file"));
		assertEquals(error.getOldCommitId(), git.getRepository().resolve(ref));
		assertEquals("old", gitService.getBlob(project, error.getOldCommitId(), "file.txt").getText().getContent());
		verifyNoInteractions(listenerRegistry);
	}

	@Test
	public void testInitialWikiCommit() throws IOException {
		var project = new Project();
		String path = "docs/wiki/Home.md";
		var edits = new BlobEdits(Set.of(), Map.of(path,
				new BlobContent("# Home".getBytes(java.nio.charset.StandardCharsets.UTF_8), FileMode.REGULAR_FILE.getBits())));
		assertNull(git.getRepository().resolve("refs/heads/main"));
		ObjectId commitId = gitService.commit(project, edits, "refs/heads/main", ObjectId.zeroId(),
				ObjectId.zeroId(), user, "Add wiki home page", false);
		assertEquals(commitId, git.getRepository().resolve("refs/heads/main"));
		assertEquals("main", gitService.getDefaultBranch(project));
		assertEquals("# Home", gitService.getBlob(project, commitId, path).getText().getContent());
		try (var walk = new RevWalk(git.getRepository())) {
			assertEquals(0, walk.parseCommit(commitId).getParentCount());
		}
		var exception = org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () -> gitService.commit(project, edits,
				"refs/heads/main", ObjectId.zeroId(), ObjectId.zeroId(), user, "Stale initial wiki save", false));
		assertNotNull(ExceptionUtils.find(exception, ObsoleteCommitException.class));
		assertEquals(commitId, git.getRepository().resolve("refs/heads/main"));
	}

	@Test
	public void testGetUnregisteredGitLink() throws IOException {
		addFileAndCommit("README.md", "test", "initial commit");
		ObjectId gitLinkId = ObjectId.fromString("0123456789012345678901234567890123456789");
		var dirCache = git.getRepository().lockDirCache();
		var editor = dirCache.editor();
		editor.add(new PathEdit("unregistered") {

			@Override
			public void apply(DirCacheEntry entry) {
				entry.setFileMode(FileMode.GITLINK);
				entry.setObjectId(gitLinkId);
			}

		});
		editor.commit();
		ObjectId commitId = ObjectId.fromString(commit("add unregistered gitlink"));

		Blob blob = gitService.getBlob(new Project(), commitId, "unregistered");

		assertEquals(gitLinkId.name(), blob.getText().getContent());
		Submodule submodule = Submodule.fromString(blob.getText().getContent());
		assertNull(submodule.getUrl());
		assertEquals(gitLinkId.name(), submodule.getCommitId());
	}
	
	@Test
	public void testRemoveFile() throws IOException {
		createDir("client");
		addFileAndCommit("client/a.java", "a", "add a");
		addFileAndCommit("client/b.java", "b", "add b");
		
		createDir("server/src/com/example/a");
		createDir("server/src/com/example/b");
		addFileAndCommit("server/src/com/example/a/a.java", "a", "add a");
		addFileAndCommit("server/src/com/example/b/b.java", "b", "add b");
		
		String refName = "refs/heads/main";
		ObjectId oldCommitId = git.getRepository().resolve(refName);
		
		BlobEdits edits = new BlobEdits(Sets.newHashSet("/server/src/com/example/a//a.java"), Maps.newHashMap());
		ObjectId newCommitId = gitService.commit(new Project(), edits, refName, oldCommitId, oldCommitId, 
				user, "test delete", false);
		
		try (RevWalk revWalk = new RevWalk(git.getRepository())) {
			RevTree revTree = revWalk.parseCommit(newCommitId).getTree();
			assertNull(TreeWalk.forPath(git.getRepository(), "server/src/com/example/a", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "server/src/com/example/b/b.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "client/a.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "client/b.java", revTree));
		}
	}

	@Test
	public void testRemoveNonExistentFile() throws IOException {
		createDir("client");
		addFileAndCommit("client/a.java", "a", "add a");
		addFileAndCommit("client/b.java", "b", "add b");
		
		createDir("server/src/com/example/a");
		createDir("server/src/com/example/b");
		addFileAndCommit("server/src/com/example/a/a.java", "a", "add a");
		addFileAndCommit("server/src/com/example/b/b.java", "b", "add b");
		
		String refName = "refs/heads/main";
		ObjectId oldCommitId = git.getRepository().resolve(refName);

		BlobEdits edits = new BlobEdits(
				Sets.newHashSet("/server/src/com/example/c//c.java"), Maps.newHashMap());
		try {
			gitService.commit(new Project(), edits, refName, oldCommitId, oldCommitId, 
					user, "test delete", false);
			assertTrue(false, "An ObjectNotExistException should be thrown");
		} catch (Exception e) {
			if (ExceptionUtils.find(e, NotFoundException.class) == null)
				throw ExceptionUtils.unchecked(e);
		}
	}
	
	@Test
	public void testMoveFiles() throws IOException {
		createDir("client");
		addFileAndCommit("client/a.java", "a", "add a");
		addFileAndCommit("client/b.java", "b", "add b");
		
		createDir("server/src/com/example/a");
		createDir("server/src/com/example/b");
		addFileAndCommit("server/src/com/example/a/a.java", "a", "add a");
		addFileAndCommit("server/src/com/example/b/b.java", "b", "add b");
		
		String refName = "refs/heads/main";
		ObjectId oldCommitId = git.getRepository().resolve(refName);

		Set<String> oldPaths = Sets.newHashSet("server/src/com/example/a/a.java", 
				"server/src/com/example/b/b.java");
		Map<String, BlobContent> newBlobs = new HashMap<>();
		newBlobs.put("client/c.java", new BlobContent("a".getBytes(), FileMode.REGULAR_FILE.getBits()));
		newBlobs.put("client/d.java", new BlobContent("a".getBytes(), FileMode.REGULAR_FILE.getBits()));
		BlobEdits edits = new BlobEdits(oldPaths, newBlobs);
		ObjectId newCommitId = gitService.commit(new Project(), edits, refName, oldCommitId, 
				oldCommitId, user, "test rename", false);
		try (RevWalk revWalk = new RevWalk(git.getRepository())) {
			RevTree revTree = revWalk.parseCommit(newCommitId).getTree();
			assertNotNull(TreeWalk.forPath(git.getRepository(), "client/a.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "client/b.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "client/c.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "client/d.java", revTree));
			assertNull(TreeWalk.forPath(git.getRepository(), "server/src/com/example/a", revTree));
			assertNull(TreeWalk.forPath(git.getRepository(), "server/src/com/example/b", revTree));
		}
	}
	
	@Test
	public void shouldFailIfOldPathIsTreeWhenRename() throws IOException {
		createDir("client");
		addFileAndCommit("client/a.java", "a", "add a");
		addFileAndCommit("client/b.java", "b", "add b");
		
		createDir("server/src/com/example/a");
		createDir("server/src/com/example/b");
		addFileAndCommit("server/src/com/example/a/a.java", "a", "add a");
		addFileAndCommit("server/src/com/example/b/b.java", "b", "add b");
		
		String refName = "refs/heads/main";
		ObjectId oldCommitId = git.getRepository().resolve(refName);
		
		Map<String, BlobContent> newBlobs = new HashMap<>();
		newBlobs.put("client/c.java", new BlobContent("a".getBytes(), FileMode.REGULAR_FILE.getBits()));
		BlobEdits edits = new BlobEdits(Sets.newHashSet("server/src/com/example/a"), newBlobs);
		ObjectId newCommitId = gitService.commit(new Project(), edits, refName, oldCommitId, 
				oldCommitId, user, "test rename", false);
		try (RevWalk revWalk = new RevWalk(git.getRepository())) {
			RevTree revTree = revWalk.parseCommit(newCommitId).getTree();
			assertNotNull(TreeWalk.forPath(git.getRepository(), "client/c.java", revTree));
			assertNull(TreeWalk.forPath(git.getRepository(), "server/src/com/example/a", revTree));
		}
	}
	
	@Test
	public void shouldFailIfNewPathIsNotUnderTreeWhenRename() throws IOException {
		createDir("client");
		addFileAndCommit("client/a.java", "a", "add a");
		addFileAndCommit("client/b.java", "b", "add b");
		
		createDir("server/src/com/example/a");
		createDir("server/src/com/example/b");
		addFileAndCommit("server/src/com/example/a/a.java", "a", "add a");
		addFileAndCommit("server/src/com/example/b/b.java", "b", "add b");
		
		String refName = "refs/heads/main";
		ObjectId oldCommitId = git.getRepository().resolve(refName);
		
		Map<String, BlobContent> newBlobs = new HashMap<>();
		newBlobs.put("client/a.java/a.java", 
				new BlobContent("a".getBytes(), FileMode.REGULAR_FILE.getBits()));
		BlobEdits edits = new BlobEdits(Sets.newHashSet("server/src/com/example/a/a.java"), newBlobs);
		try {
			gitService.commit(new Project(), edits, refName, oldCommitId, oldCommitId, user, 
					"test rename tree", false);
			assertTrue(false, "A NotTreeException should be thrown");
		} catch (Exception e) {
			if (ExceptionUtils.find(e, NotTreeException.class) == null)
				throw ExceptionUtils.unchecked(e);
		}
	}
	
	@Test
	public void testAddFile() throws IOException {
		createDir("client");
		addFileAndCommit("client/a.java", "a", "add a");
		addFileAndCommit("client/b.java", "b", "add b");
		
		createDir("server/src/com/example/a");
		createDir("server/src/com/example/b");
		addFileAndCommit("server/src/com/example/a/a.java", "a", "add a");
		addFileAndCommit("server/src/com/example/b/b.java", "b", "add b");
		
		String refName = "refs/heads/main";
		ObjectId oldCommitId = git.getRepository().resolve(refName);

		Map<String, BlobContent> newBlobs = new HashMap<>();
		newBlobs.put("/server/src/com/example/c/c.java", 
				new BlobContent("c".getBytes(), FileMode.REGULAR_FILE.getBits()));
		newBlobs.put("/server/src/com/example/d/d.java", 
				new BlobContent("d".getBytes(), FileMode.REGULAR_FILE.getBits()));
		BlobEdits edits = new BlobEdits(Sets.newHashSet(), newBlobs);
		ObjectId newCommitId = gitService.commit(new Project(), edits, refName, oldCommitId, 
				oldCommitId, user, "test add", false);
		
		try (RevWalk revWalk = new RevWalk(git.getRepository())) {
			RevTree revTree = revWalk.parseCommit(newCommitId).getTree();
			assertNotNull(TreeWalk.forPath(git.getRepository(), "server/src/com/example/a/a.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "server/src/com/example/b/b.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "server/src/com/example/c/c.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "server/src/com/example/d/d.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "client/a.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "client/b.java", revTree));
		}
		
		oldCommitId = newCommitId;
		newBlobs = new HashMap<>();
		newBlobs.put("/common/common.java", new BlobContent("common".getBytes(), FileMode.REGULAR_FILE.getBits()));
		edits = new BlobEdits(Sets.newHashSet(), newBlobs);
		newCommitId = gitService.commit(new Project(), edits, refName, oldCommitId, oldCommitId, 
				user, "test add", false);
		
		try (RevWalk revWalk = new RevWalk(git.getRepository())) {
			RevTree revTree = revWalk.parseCommit(newCommitId).getTree();
			assertNotNull(TreeWalk.forPath(git.getRepository(), "server/src/com/example/a/a.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "server/src/com/example/b/b.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "server/src/com/example/c/c.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "client/a.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "client/b.java", revTree));
			assertNotNull(TreeWalk.forPath(git.getRepository(), "common/common.java", revTree));
		}
	}
	
	@Test
	public void testAddDuplicates() throws IOException {
		addFileAndCommit("file", "", "first commit");
				
		String refName = "refs/heads/main";
		ObjectId oldCommitId = git.getRepository().resolve(refName);

		Map<String, BlobContent> newBlobs = new HashMap<>();
		newBlobs.put("/dir/file", new BlobContent("c".getBytes(), FileMode.REGULAR_FILE.getBits()));
		newBlobs.put("/dir/file/a.java", new BlobContent("d".getBytes(), FileMode.REGULAR_FILE.getBits()));
		BlobEdits edits = new BlobEdits(Sets.newHashSet(), newBlobs);
		try {
			gitService.commit(new Project(), edits, refName, oldCommitId, oldCommitId, user, 
					"test add", false);
			assertTrue(false, "An ObjectAlreadyException should be thrown");
		} catch (Exception e) {
			if (ExceptionUtils.find(e, ObjectAlreadyExistsException.class) == null)
				throw ExceptionUtils.unchecked(e);
		}
	}
	
	@Test
	public void testOrder() throws IOException {
		addFileAndCommit("file", "", "first commit");
		createDir("client/security");
		addFileAndCommit("client/security/file", "a", "add a");
				
		String refName = "refs/heads/main";
		ObjectId oldCommitId = git.getRepository().resolve(refName);

		Map<String, BlobContent> newBlobs = new HashMap<>();
		newBlobs.put("client/dir2/file4", 
				new BlobContent("c".getBytes(), FileMode.REGULAR_FILE.getBits()));
		newBlobs.put("client/security/dir1/file2", 
				new BlobContent("d".getBytes(), FileMode.REGULAR_FILE.getBits()));
		newBlobs.put("client/security/dir2/file3", 
				new BlobContent("d".getBytes(), FileMode.REGULAR_FILE.getBits()));
		newBlobs.put("client/dir1/file1", 
				new BlobContent("d".getBytes(), FileMode.REGULAR_FILE.getBits()));
		newBlobs.put("client/security/dir1/subdir/file", 
				new BlobContent("d".getBytes(), FileMode.REGULAR_FILE.getBits()));
		newBlobs.put("client/dir1/file0", 
				new BlobContent("d".getBytes(), FileMode.REGULAR_FILE.getBits()));
		newBlobs.put("server/file2", 
				new BlobContent("d".getBytes(), FileMode.REGULAR_FILE.getBits()));
		newBlobs.put("server/file1", 
				new BlobContent("d".getBytes(), FileMode.REGULAR_FILE.getBits()));
		BlobEdits edits = new BlobEdits(Sets.newHashSet(), newBlobs);
		ObjectId newCommitId = gitService.commit(new Project(), edits, refName, oldCommitId, 
				oldCommitId, user, "test add", false);

		List<String> paths = new ArrayList<>();
		try (	RevWalk revWalk = new RevWalk(git.getRepository());
				TreeWalk treeWalk = new TreeWalk(git.getRepository());) {
			treeWalk.addTree(revWalk.parseCommit(newCommitId).getTree());
			treeWalk.setRecursive(true);
			while (treeWalk.next()) {
				paths.add(treeWalk.getPathString());
			}
		}

		assertEquals(10, paths.size());
		assertEquals("client/dir1/file0", paths.get(0));
		assertEquals("client/dir1/file1", paths.get(1));
		assertEquals("client/dir2/file4", paths.get(2));
		assertEquals("client/security/dir1/file2", paths.get(3));
		assertEquals("client/security/dir1/subdir/file", paths.get(4));
		assertEquals("client/security/dir2/file3", paths.get(5));
		assertEquals("client/security/file", paths.get(6));
		assertEquals("file", paths.get(7));
		assertEquals("server/file1", paths.get(8));
		assertEquals("server/file2", paths.get(9));
	}
	
	@Test
	public void testModifyFile() throws IOException {
		createDir("a");
		addFileAndCommit("a/file.java", "", "add a/file.java");
		
		createDir("a.b");
		addFileAndCommit("a.b/file2.java", "", "add a.b/file.java");
		addFileAndCommit("a.b/file1.java", "", "add a.b/file.java");
		addFileAndCommit("a.b/file1", "", "add a.b/file.java");
		
		String refName = "refs/heads/main";
		ObjectId oldCommitId = git.getRepository().resolve(refName);

		List<String> oldPaths = new ArrayList<>();
		try (	RevWalk revWalk = new RevWalk(git.getRepository());
				TreeWalk treeWalk = new TreeWalk(git.getRepository());) {
			treeWalk.addTree(revWalk.parseCommit(oldCommitId).getTree());
			while (treeWalk.next())
				oldPaths.add(treeWalk.getPathString());
		}
		
		Map<String, BlobContent> newBlobs = new HashMap<>();
		newBlobs.put("a.b/file2.java", 
				new BlobContent("hello".getBytes(), FileMode.REGULAR_FILE.getBits()));
		BlobEdits edits = new BlobEdits(Sets.newHashSet("a.b/file2.java"), newBlobs);
		ObjectId newCommitId = gitService.commit(new Project(), edits, refName, 
				oldCommitId, oldCommitId, user, "test modify", false);

		List<String> newPaths = new ArrayList<>();
		try (	RevWalk revWalk = new RevWalk(git.getRepository());
				TreeWalk treeWalk = new TreeWalk(git.getRepository());) {
			treeWalk.addTree(revWalk.parseCommit(newCommitId).getTree());
			while (treeWalk.next())
				newPaths.add(treeWalk.getPathString());
		}
		
		assertEquals(oldPaths, newPaths);
	}
	
	@Test
	public void testOverwriteExistFile() throws IOException {
		createDir("client");
		addFileAndCommit("client/a.java", "a", "add a");
		addFileAndCommit("client/b.java", "b", "add b");
		
		createDir("server/src/com/example/a");
		createDir("server/src/com/example/b");
		addFileAndCommit("server/src/com/example/a/a.java", "a", "add a");
		addFileAndCommit("server/src/com/example/b/b.java", "b", "add b");
		
		String refName = "refs/heads/main";
		ObjectId oldCommitId = git.getRepository().resolve(refName);

		Set<String> oldPaths = Sets.newHashSet("server/src/com/example/b/b.java");
		Map<String, BlobContent> newBlobs = new HashMap<>();
		newBlobs.put("client/a.java", 
				new BlobContent("a".getBytes(), FileMode.REGULAR_FILE.getBits()));
		newBlobs.put("server/src/a.java", 
				new BlobContent("a".getBytes(), FileMode.REGULAR_FILE.getBits()));
		newBlobs.put("server/src/com/example/b/b.java", 
				new BlobContent("a".getBytes(), FileMode.REGULAR_FILE.getBits()));
		
		BlobEdits edits = new BlobEdits(oldPaths, newBlobs);
		ObjectId newCommitId = gitService.commit(new Project(), edits, refName, 
				oldCommitId, oldCommitId, user, "test rename tree", false);
		
		List<String> paths = new ArrayList<>();
		try (	RevWalk revWalk = new RevWalk(git.getRepository());
				TreeWalk treeWalk = new TreeWalk(git.getRepository());) {
			treeWalk.addTree(revWalk.parseCommit(newCommitId).getTree());
			treeWalk.setRecursive(true);
			while (treeWalk.next()) {
				paths.add(treeWalk.getPathString());
			}
		}

		assertEquals(5, paths.size());
		assertEquals("client/a.java", paths.get(0));
		assertEquals("client/b.java", paths.get(1));
		assertEquals("server/src/a.java", paths.get(2));
		assertEquals("server/src/com/example/a/a.java", paths.get(3));
		assertEquals("server/src/com/example/b/b.java", paths.get(4));
	}
	
	@Test
	public void testObsoleteOldCommit() throws IOException {
		addFileAndCommit("a.java", "a", "add a");
		
		String refName = "refs/heads/main";
		ObjectId oldCommitId = git.getRepository().resolve(refName);
		
		addFileAndCommit("b.java", "b", "add b");
		
		ObjectId newCommitId = git.getRepository().resolve(refName);

		Map<String, BlobContent> newBlobs = new HashMap<>();
		newBlobs.put("/server/src/com/example/c/c.java", 
				new BlobContent("c".getBytes(), FileMode.REGULAR_FILE.getBits()));
		BlobEdits edits = new BlobEdits(Sets.newHashSet(), newBlobs);
		try {
			gitService.commit(new Project(), edits, refName, oldCommitId, oldCommitId, user, 
					"test add", false);
			assertTrue(false, "An ObsoleteCommitException should be thrown");
		} catch (Exception e) {
			ObsoleteCommitException obsoleteCommitException = 
					ExceptionUtils.find(e, ObsoleteCommitException.class);
			if (obsoleteCommitException != null)
				assertTrue(newCommitId.equals(obsoleteCommitException.getOldCommitId()));
		}
	}
	
}
