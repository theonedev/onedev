package io.onedev.server.git;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.onedev.commons.utils.ZipUtils;
import io.onedev.server.git.pullrequest.ComparisonBase;
import io.onedev.server.git.pullrequest.PullRequestGit;
import io.onedev.server.git.pullrequest.PullRequestMergeResult;
import io.onedev.server.model.support.pullrequest.MergeStrategy;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.diff.DiffEntry.ChangeType;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.transport.PacketLineOut;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.util.io.NullOutputStream;
import org.junit.jupiter.api.Test;

import com.google.common.collect.Sets;
import com.google.common.io.Resources;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.commons.utils.FileUtils;

public class GitUtilsTest extends AbstractGitTest {

	@Test
	public void testAdvertiseRefsErrorResponse() {
		var emptyDir = FileUtils.createTempDir();
		try {
			var stdout = new ByteArrayOutputStream();
			GitUtils.advertiseUploadRefs(emptyDir, null, stdout, false);
			var response = stdout.toString(StandardCharsets.UTF_8);
			assertTrue(response.contains("ERR "));
			assertTrue(response.contains("does not appear to be a git repository"));
			assertTrue(response.endsWith("0000"));

			stdout.reset();
			GitUtils.advertiseReceiveRefs(emptyDir, null, stdout, false);
			response = stdout.toString(StandardCharsets.UTF_8);
			assertTrue(response.contains("ERR "));
			assertTrue(response.contains("does not appear to be a git repository"));
			assertTrue(response.endsWith("0000"));
		} finally {
			FileUtils.deletePath(emptyDir);
		}
	}

	@Test
	public void testUploadPackErrorResponse() throws Exception {
		var existingObject = addFileAndCommit("file", "content", "initial");
		var missingObject = "4d70cd380dcc3d21e6450f77b8aeddd8994e1f9d";
		var stdin = new ByteArrayOutputStream();
		var packet = new PacketLineOut(stdin);
		packet.writeString("command=fetch\n");
		packet.writeString("agent=git/2.43.0\n");
		packet.writeString("object-format=sha1\n");
		packet.writeDelim();
		packet.writeString("thin-pack\n");
		packet.writeString("no-progress\n");
		packet.writeString("ofs-delta\n");
		packet.writeString("want " + existingObject + "\n");
		packet.writeString("want " + missingObject + "\n");
		packet.writeString("have " + existingObject + "\n");
		packet.end();

		var stdout = new ByteArrayOutputStream();
		GitUtils.uploadPack(git.getRepository().getDirectory(), Collections.emptyMap(), "version=2",
				new ByteArrayInputStream(stdin.toByteArray()), stdout, false);

		var expected = new ByteArrayOutputStream();
		packet = new PacketLineOut(expected);
		packet.writeString("ERR upload-pack: not our ref " + missingObject);
		assertArrayEquals(expected.toByteArray(), stdout.toByteArray());
	}

	@Test
	public void testReceivePackErrorResponse() {
		var stdout = new ByteArrayOutputStream();
		GitUtils.receivePack(git.getRepository().getDirectory(), Collections.emptyMap(), null,
				new ByteArrayInputStream("invalid request".getBytes(StandardCharsets.UTF_8)), stdout, false);

		var response = stdout.toString(StandardCharsets.UTF_8);
		assertTrue(response.contains("ERR "));
		assertTrue(response.contains("bad line length character"));
		assertTrue(response.endsWith("0000"));
	}

	@Test
	public void testExactOnlyRenameDetection() {
		try (var formatter = new DiffFormatter(NullOutputStream.INSTANCE)) {
			GitUtils.configureDiffFormatter(formatter, git.getRepository());
			assertEquals(-1, formatter.getRenameDetector().getRenameLimit());
		}

		addFile("old-exact", "same");
		addFile("old-similar", "before");
		var oldCommit = commit("add files");

		rm("old-exact", "old-similar");
		addFile("new-exact", "same");
		addFile("new-similar", "before and after");
		var newCommit = commit("move files");

		var diffs = GitUtils.diff(git.getRepository(),
				ObjectId.fromString(oldCommit), ObjectId.fromString(newCommit));
		assertTrue(diffs.stream().anyMatch(it -> it.getChangeType() == ChangeType.RENAME
				&& it.getOldPath().equals("old-exact") && it.getNewPath().equals("new-exact")));
		assertTrue(diffs.stream().anyMatch(it -> it.getChangeType() == ChangeType.DELETE
				&& it.getOldPath().equals("old-similar")));
		assertTrue(diffs.stream().anyMatch(it -> it.getChangeType() == ChangeType.ADD
				&& it.getNewPath().equals("new-similar")));
	}

	@Test
	void checksReadOnlyTipsBeforeUpdatingAnyRefs() throws Exception {
		var repository = git.getRepository();
		var trunk = "refs/heads/main";
		var source = "refs/heads/source";
		var merge = "refs/pull/1/merge";
		var base = ObjectId.fromString(addFileAndCommit("base", "base", "Base"));
		var newTrunk = writeCommit(base, "New trunk", base);
		updateRef(source, newTrunk.name(), null);
		var updates = Map.of(trunk, newTrunk, merge, newTrunk);

		assertFalse(GitUtils.updateRefsAtomically(repository, Map.of(trunk, base, merge, ObjectId.zeroId(), source, base), updates, false));
		assertEquals(base, repository.resolve(trunk));
		assertNull(repository.resolve(merge));
		assertTrue(GitUtils.updateRefsAtomically(repository, Map.of(trunk, base, merge, ObjectId.zeroId(), source, newTrunk), updates, false));
		assertEquals(newTrunk, repository.resolve(trunk));
		assertEquals(newTrunk, repository.resolve(merge));
	}

	@Test
	void busySurvivorReleasesTrunkForAnotherLanding() throws Exception {
		var repository = git.getRepository();
		var trunk = "refs/heads/main";
		var survivor = "refs/heads/survivor";
		var base = ObjectId.fromString(addFileAndCommit("base", "base", "Base"));
		var next = writeCommit(base, "Next", base);
		updateRef(survivor, base.name(), null);
		var config = repository.getConfig();
		config.load();
		config.setInt("core", null, "filesRefLockTimeout", 8000);
		config.save();
		var expected = new LinkedHashMap<String, ObjectId>();
		expected.put(trunk, base);
		expected.put(survivor, base);
		var updates = Map.of(survivor, next);
		var lock = Files.createFile(repository.getDirectory().toPath().resolve(survivor + ".lock"));
		try {
			var busy = assertTimeout(Duration.ofSeconds(3), () -> assertThrows(ExplicitException.class,
					() -> GitUtils.updateRefsAtomically(repository, expected, updates, true)));
			assertEquals("A branch is busy", busy.getMessage());
			assertEquals(base, repository.resolve(survivor));
			assertTrue(GitUtils.updateRefsAtomically(repository, Map.of(trunk, base), Map.of(trunk, next), false));
		} finally {
			Files.delete(lock);
		}
		assertFalse(GitUtils.updateRefsAtomically(repository, expected, updates, true));
		assertEquals(base, repository.resolve(survivor));
	}

	@Test
	public void testMergeWithoutConflicts() throws Exception {
		addFileAndCommit("initial", "", "initial");
		git.checkout().setCreateBranch(true).setName("dev").call();
		addFileAndCommit("dev1", "", "dev1");
		addFileAndCommit("dev2", "", "dev2");
		git.checkout().setName("main").call();
		addFileAndCommit("main1", "", "main1");
		addFileAndCommit("main2", "", "main2");
		var repository = git.getRepository();
		ObjectId mainId = repository.resolve("main");
		ObjectId devId = repository.resolve("dev");
		var merge = mergeBranches(repository, mainId, devId);
		assertNull(merge.failure());
		try (	RevWalk revWalk = new RevWalk(git.getRepository());
				TreeWalk treeWalk = new TreeWalk(git.getRepository())) {
			RevCommit mergeCommit = revWalk.parseCommit(merge.commit());
			treeWalk.addTree(mergeCommit.getTree());
			Set<String> files = new HashSet<>();
			while (treeWalk.next()) {
				files.add(treeWalk.getPathString());
			}
			assertEquals(Sets.newHashSet("initial", "dev1", "dev2", "main1", "main2"), files);
			assertEquals(2, mergeCommit.getParentCount());
			assertEquals(mainId, mergeCommit.getParent(0));
			assertEquals(devId, mergeCommit.getParent(1));
		}
	}

	@Test
	public void testMergeWithContentConflict() throws Exception {
		addFileAndCommit("initial", "", "initial");
		git.checkout().setCreateBranch(true).setName("dev").call();
		addFileAndCommit("dev1", "", "dev1");
		addFileAndCommit("conflict", "1", "dev2");
		git.checkout().setName("main").call();
		addFileAndCommit("main1", "", "main1");
		addFileAndCommit("conflict", "2", "main2");

		var repository = git.getRepository();
		assertMergeConflict(repository);
		var mergedTree = mergeTreePreferring(repository, "dev", "main");
		assertEquals("1", readText(repository, mergedTree, "conflict"));
		assertEquals(Set.of("conflict", "dev1"), GitUtils.getChangedFilesBetweenTrees(
				repository, repository.resolve("main^{tree}"), mergedTree));
	}
	
	@Test
	public void testMergeWithDeletionAndModificationConflict() throws Exception {
		addFileAndCommit("file", "", "initial commit");
		git.checkout().setCreateBranch(true).setName("dev").call();
		removeFileAndCommit("file", "remove file");
		git.checkout().setName("main").call();
		addFileAndCommit("file", "1", "main");

		var repository = git.getRepository();
		assertMergeConflict(repository);
		var mergedTree = mergeTreePreferring(repository, "dev", "main");
		try (var treeWalk = TreeWalk.forPath(repository, "file", mergedTree)) {
			assertNull(treeWalk);
		}
	}
	
	@Test
	public void testMergeWithBindaryConflict() throws Exception {
		addFileAndCommit("file", "", "initial commit");
		git.checkout().setCreateBranch(true).setName("dev").call();
		
		createDir("dir1");
		File file = new File(gitDir, "dir1/file");
		byte[] content = new byte[1000];
		for (int i=0; i<content.length; i++)
			content[i] = 1;
		FileUtils.writeByteArrayToFile(file, content);
		add("dir1/file");
		commit("add dir1/file");
		
		addFileAndCommit("dir2/file", "111\n222\n333\n444\n555\n", "add dir2/file");
		
		git.checkout().setName("main").call();
		
		createDir("dir1");
		file = new File(gitDir, "dir1/file");
		content = new byte[2000];
		for (int i=0; i<content.length; i++)
			content[i] = 2;
		FileUtils.writeByteArrayToFile(file, content);
		add("dir1/file");
		commit("add dir1/file");
		
		addFileAndCommit("dir2/file", "111\n222\n333\n444\n555\naaa\n", "add dir2/file");
		
		var repository = git.getRepository();
		assertMergeConflict(repository);
		var mainTree = mergeTreePreferring(repository, "main", "dev");
		assertEquals(2000, readBlob(repository, mainTree, "dir1/file").getSize());
		assertEquals("111\n222\n333\n444\n555\naaa\n", readText(repository, mainTree, "dir2/file"));

		var devTree = mergeTreePreferring(repository, "dev", "main");
		assertEquals(1000, readBlob(repository, devTree, "dir1/file").getSize());
		assertEquals("111\n222\n333\n444\n555\n", readText(repository, devTree, "dir2/file"));
	}
	
	@Test
	public void testMergeWithFileAndFolderConflict() throws Exception {
		addFileAndCommit("file", "", "initial commit");
		git.checkout().setCreateBranch(true).setName("dev").call();
		
		git.checkout().setName("main").call();
		createDir("newpath");
		addFileAndCommit("newpath/file", "1", "new path");
		
		git.checkout().setName("dev").call();
		addFileAndCommit("newpath", "2", "new path");

		var repository = git.getRepository();
		assertMergeConflict(repository);
		var mainTree = mergeTreePreferring(repository, "main", "dev");
		try (var treeWalk = TreeWalk.forPath(repository, "newpath", mainTree)) {
			assertEquals(FileMode.TREE, treeWalk.getFileMode());
		}
		assertEquals("1", readText(repository, mainTree, "newpath/file"));

		var devTree = mergeTreePreferring(repository, "dev", "main");
		assertEquals("2", readText(repository, devTree, "newpath"));
	}	
	
	@Test
	public void testMergeWithLinkAndLinkConflict() throws Exception {
		File tempDir;
		
		tempDir = FileUtils.createTempDir();
		try (InputStream is = Resources.getResource(GitUtilsTest.class, "git-conflict-link-link.zip").openStream()) {
			ZipUtils.unzip(is, tempDir);
			try (Git git = Git.open(tempDir)) {
				var repository = git.getRepository();
				assertMergeConflict(repository);
				var mainTree = mergeTreePreferring(repository, "main", "dev");
				assertGitLink(repository, mainTree);
				assertTrue(readText(repository, mainTree, ".gitmodules").trim().endsWith("/home/robin/temp/lib"));
			}
		} finally {
			FileUtils.deletePath(tempDir, 3);
		}
	}
	
	@Test
	public void testMergeWithLinkAndFileConflict() throws Exception {
		File tempDir;
		
		tempDir = FileUtils.createTempDir();
		try (InputStream is = Resources.getResource(GitUtilsTest.class, "git-conflict-link-file.zip").openStream()) {
			ZipUtils.unzip(is, tempDir);
			try (Git git = Git.open(tempDir)) {
				var repository = git.getRepository();
				assertMergeConflict(repository);
				var mainTree = mergeTreePreferring(repository, "main", "dev");
				assertGitLink(repository, mainTree);
				assertTrue(readText(repository, mainTree, ".gitmodules").trim().endsWith("/home/robin/temp/lib"));

				var devTree = mergeTreePreferring(repository, "dev", "main");
				assertEquals("lib", readText(repository, devTree, "lib").trim());
			}
		} finally {
			FileUtils.deletePath(tempDir, 3);
		}	
		
	}	
	
	@Test
	public void testMergeWithLinkAndDirConflict() throws Exception {
		File tempDir;
		
		tempDir = FileUtils.createTempDir();
		try (InputStream is = Resources.getResource(GitUtilsTest.class, "git-conflict-link-dir.zip").openStream()) {
			ZipUtils.unzip(is, tempDir);
			try (Git git = Git.open(tempDir)) {
				var repository = git.getRepository();
				assertMergeConflict(repository);
				var mainTree = mergeTreePreferring(repository, "main", "dev");
				assertGitLink(repository, mainTree);
				assertTrue(readText(repository, mainTree, ".gitmodules").trim().endsWith("/home/robin/temp/lib/"));

				var devTree = mergeTreePreferring(repository, "dev", "main");
				assertEquals("", readText(repository, devTree, "lib/file"));
			}
		} finally {
			deleteDir(tempDir, 3);
		}			
	}	

	private PullRequestMergeResult mergeBranches(Repository repository, ObjectId main, ObjectId dev) throws IOException {
		var base = new ComparisonBase(GitUtils.getMergeBase(repository, main, dev), true);
		return PullRequestGit.merge(repository, MergeStrategy.CREATE_MERGE_COMMIT, base,
				dev, main, List.of(), user, user, "merge commit", null);
	}

	private void assertMergeConflict(Repository repository) throws IOException {
		var result = mergeBranches(repository, repository.resolve("main"), repository.resolve("dev"));
		assertNull(result.commit());
		assertEquals(PullRequestMergeResult.Cause.MERGE_CONFLICT, result.failure().cause());
	}

	private static ObjectId mergeTreePreferring(Repository repository, String preferredBranch, String otherBranch)
			throws IOException {
		try (var walk = new RevWalk(repository); var inserter = repository.newObjectInserter()) {
			var preferred = walk.parseCommit(repository.resolve(preferredBranch));
			var tree = GitUtils.mergeTree(repository, inserter, null, preferred, repository.resolve(otherBranch),
					preferred, new HashSet<>());
			inserter.flush();
			return tree;
		}
	}

	private static void assertGitLink(Repository repository, ObjectId tree) throws IOException {
		try (var walk = TreeWalk.forPath(repository, "lib", tree)) {
			assertNotNull(walk);
			assertEquals(FileMode.GITLINK, walk.getFileMode(0));
		}
	}

	private static ObjectLoader readBlob(Repository repository, ObjectId tree, String path) throws IOException {
		try (var walk = TreeWalk.forPath(repository, path, tree)) {
			return repository.open(walk.getObjectId(0));
		}
	}

	private static String readText(Repository repository, ObjectId tree, String path) throws IOException {
		return new String(readBlob(repository, tree, path).getBytes(), StandardCharsets.UTF_8);
	}

	@Test
	public void testNormalizeForBranch() {
		assertNull(GitUtils.normalizeForBranch(""));
		assertNull(GitUtils.normalizeForBranch("   "));
		assertNull(GitUtils.normalizeForBranch("---"));
		assertNull(GitUtils.normalizeForBranch("中文测试"));

		assertEquals("fix-bug", GitUtils.normalizeForBranch("Fix bug"));
		assertEquals("fix-bug", GitUtils.normalizeForBranch("Fix  bug"));
		assertEquals("fix-bug", GitUtils.normalizeForBranch("  Fix bug  "));
		assertEquals("fix-bug", GitUtils.normalizeForBranch("-Fix bug-"));

		assertEquals("add-feature-123", GitUtils.normalizeForBranch("Add feature #123"));
		assertEquals("some-title", GitUtils.normalizeForBranch("Some Title!"));
		assertEquals("issue-with-special-chars",
				GitUtils.normalizeForBranch("Issue with special chars: *?[]\\"));

		assertEquals("already-valid", GitUtils.normalizeForBranch("already-valid"));
		assertEquals("lowercase", GitUtils.normalizeForBranch("LOWERCASE"));
		assertEquals("abc123", GitUtils.normalizeForBranch("ABC123"));
	}

}
