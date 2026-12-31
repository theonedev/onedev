package io.onedev.server.git.pullrequest;

import com.google.common.collect.Sets;
import io.onedev.server.event.system.SystemStopped;
import io.onedev.server.git.AbstractGitTest;
import io.onedev.server.git.GitUtils;
import io.onedev.server.model.support.pullrequest.MergeStrategy;
import io.onedev.server.service.ProjectService;
import io.onedev.server.xodus.DefaultPullRequestInfoService;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PullRequestGitTest extends AbstractGitTest {

	@Test
	void incrementalDiffExcludesReviewedChangesAndTargetChangesAfterRebaseOrMerge() throws Exception {
		var repo = git.getRepository();
		var base = ObjectId.fromString(addFileAndCommit("base", "base", "Base"));
		var reviewed = ObjectId.fromString(addFileAndCommit("feature", "reviewed", "Review"));
		git.checkout().setName(base.name()).call();
		var target = ObjectId.fromString(addFileAndCommit("upstream", "new", "Advance target"));
		var rebased = ObjectId.fromString(addFileAndCommit("feature", "reviewed", "Rebase"));
		var merged = writeCommit(rebased, "Merge target", reviewed, target);
		var updated = ObjectId.fromString(addFileAndCommit("fix", "fix", "Address feedback"));
		var projects = mock(ProjectService.class);
		when(projects.getInfoDir(1L)).thenReturn(gitDir);
		var info = new DefaultPullRequestInfoService(projects, null, null, null, null);
		var cache = spy(info.getIncrementalComparisonBaseCache(1L));
		try {
			var left = PullRequestGit.getIncrementalComparisonBase(repo, base, reviewed, target, cache);
			assertTrue(left.synthetic());
			assertTrue(left.clean());
			assertTrue(GitUtils.getChangedFiles(repo, left.commit(), rebased).isEmpty());
			assertTrue(GitUtils.getChangedFiles(repo, left.commit(), merged).isEmpty());
			assertEquals(List.of("fix"), List.copyOf(GitUtils.getChangedFiles(repo, left.commit(), updated)));
			assertEquals(left, PullRequestGit.getIncrementalComparisonBase(repo, base, reviewed, target, cache));
			verify(cache, times(1)).put(List.of(base, target), reviewed, left);
		} finally {
			info.on((SystemStopped) null);
		}
	}

	@Test
	void incrementalDiffShowsConflictResolutionButExcludesUnrelatedTargetEdits() throws Exception {
		var repo = git.getRepository();
		var base = ObjectId.fromString(addFileAndCommit("file", "base", "Base"));
		var reviewed = ObjectId.fromString(addFileAndCommit("file", "reviewed", "Review"));
		git.checkout().setName(base.name()).call();
		addFileAndCommit("upstream", "new", "Advance target");
		var target = ObjectId.fromString(addFileAndCommit("file", "conflicting", "Conflict"));
		var resolution = ObjectId.fromString(addFileAndCommit("file", "resolved", "Resolve conflict"));
		var left = PullRequestGit.getIncrementalComparisonBase(repo, base, reviewed, target, mock(ComparisonBase.Cache.class));
		assertFalse(left.clean());
		assertEquals(List.of("file"), List.copyOf(GitUtils.getChangedFiles(repo, left.commit(), resolution)));
		assertEquals(List.of("upstream"), List.copyOf(GitUtils.getChangedFiles(repo, reviewed, left.commit())));
	}

	@Test
	void usesOnlyTargetsRecordedByThisRequest() throws Exception {
		var repository = git.getRepository();
		var base = ObjectId.fromString(addFileAndCommit("base", "base", "Base"));
		var oldParent = ObjectId.fromString(addFileAndCommit("parent", "parent", "Original parent"));
		var child = ObjectId.fromString(addFileAndCommit("child", "child", "Child"));
		var newParent = writeCommit(oldParent, "New parent", base);

		var cache = mock(ComparisonBase.Cache.class);
		assertEquals(base, GitUtils.getMergeBase(repository, child, newParent));
		var comparison = PullRequestGit.getComparisonBase(repository, child, newParent, List.of(), cache);
		assertEquals(base, comparison.commit());
		assertFalse(comparison.synthetic());
		assertEquals(oldParent, PullRequestGit.getComparisonBase(repository, child, newParent, List.of(oldParent), cache).commit());
	}

	@Test
	void combinesAllBestBasesInDeterministicOrder() throws Exception {
		var base = ObjectId.fromString(addFileAndCommit("base", "base", "Base"));
		var left = writeCommit(base, "Left", base);
		var right = writeCommit(base, "Right", base);
		var child = writeCommit(base, "Child", left, right);
		var parent = writeCommit(base, "Parent", right, left);

		var cache = mock(ComparisonBase.Cache.class);
		var comparison = PullRequestGit.getComparisonBase(git.getRepository(), child, parent, List.of(), cache);
		assertTrue(comparison.clean());
		assertTrue(comparison.synthetic());
		try (var walk = new RevWalk(git.getRepository())) {
			var helper = walk.parseCommit(comparison.commit());
			assertEquals(List.of(left, right).stream().sorted().toList(), List.of(helper.getParents()));
		}
	}

	@Test
	void comparisonBasePreservesCleanEditAfterResolvingConflictInSameFile() throws Exception {
		// Fix the commit IDs so the conflicting pair is folded before the independent edit.
		user = new PersonIdent("foo", "foo@example.com", Instant.EPOCH, ZoneOffset.UTC);
		var middle = "\nline 2\nline 3\nline 4\nline 5\nline 6\n";
		var root = ObjectId.fromString(addFileAndCommit("file", "base" + middle + "original\n", "Base"));
		var preferred = ObjectId.fromString(addFileAndCommit("file", "preferred" + middle + "original\n", "Current target"));
		git.checkout().setName(root.name()).call();
		var conflicting = ObjectId.fromString(addFileAndCommit("file", "other" + middle + "original\n", "Conflicting"));
		git.checkout().setName(root.name()).call();
		var independent = ObjectId.fromString(addFileAndCommit("file", "base" + middle + "independent\n", "Update last line"));
		assertTrue(independent.compareTo(preferred) > 0 && independent.compareTo(conflicting) > 0);
		var expected = ObjectId.fromString(addFileAndCommit("file", "preferred" + middle + "independent\n", "Expected"));
		var head = writeCommit(expected, "Head", preferred, conflicting, independent);

		var repository = git.getRepository();
		var comparison = PullRequestGit.getComparisonBase(repository, head, preferred, List.of(conflicting, independent),
				mock(ComparisonBase.Cache.class));

		assertFalse(comparison.clean());
		try (var walk = new RevWalk(repository)) {
			assertEquals(walk.parseCommit(head).getTree(), walk.parseCommit(comparison.commit()).getTree());
		}
	}

	@Test
	void reportsTheOriginalMergeWhenItsParentsConflict() throws Exception {
		var repository = git.getRepository();
		var fork = ObjectId.fromString(addFileAndCommit("conflict", "base", "Base"));
		var left = ObjectId.fromString(addFileAndCommit("conflict", "left", "Left"));
		git.checkout().setCreateBranch(true).setName("side").setStartPoint(fork.name()).call();
		var right = ObjectId.fromString(addFileAndCommit("conflict", "right", "Right"));
		var resolution = ObjectId.fromString(addFileAndCommit("conflict", "resolved", "Resolution tree"));
		var merge = writeCommit(resolution, "Merge with manual resolution", left, right);
		var empty = writeCommit(merge, "Empty", merge);
		git.checkout().setCreateBranch(true).setName("target").setStartPoint(fork.name()).call();
		var target = ObjectId.fromString(addFileAndCommit("updated", "updated", "Advance target"));

		var result = PullRequestGit.merge(repository, MergeStrategy.REBASE_SOURCE_BRANCH_COMMITS, new ComparisonBase(fork, true),
				empty, target, List.of(target), user, user, "", null);
		assertNull(result.commit());
		assertEquals(PullRequestMergeResult.Cause.ORIGINAL_MERGE_CONFLICT, result.failure().cause());
		assertEquals(merge, result.failure().originalMerge());
		assertEquals(List.of("conflict"), result.failure().paths());
	}

	@Test
	void replayKeepsUpdatedParentChangesThatTheChildPreviouslyMerged() throws Exception {
		var repository = git.getRepository();
		var originalParent = ObjectId.fromString(addFileAndCommit("parent", "original", "Original parent"));
		var child = ObjectId.fromString(addFileAndCommit("child", "child", "Child"));
		var oldMergedTree = ObjectId.fromString(addFileAndCommit("parent", "old update", "Original merge tree"));
		git.checkout().setCreateBranch(true).setName("parent").setStartPoint(originalParent.name()).call();
		var oldParent = ObjectId.fromString(addFileAndCommit("parent", "old update", "Old update"));
		var newParent = ObjectId.fromString(addFileAndCommit("parent", "new update", "New update"));
		var source = writeCommit(oldMergedTree, "Merge parent", child, oldParent);

		var replayed = PullRequestGit.merge(repository, MergeStrategy.REBASE_SOURCE_BRANCH_COMMITS, new ComparisonBase(oldParent, true),
				source, newParent, List.of(oldParent, newParent), user, user, "", null).commit();
		assertNotNull(replayed);
		assertEquals(List.of("child"), List.copyOf(GitUtils.getChangedFiles(repository, newParent, replayed)));
		try (var walk = new RevWalk(repository)) {
			assertEquals(1, walk.parseCommit(replayed).getParentCount());
		}
	}

	@Test
	void rebaseReusesChildAlreadyBasedOnParentPreview() throws Exception {
		var repository = git.getRepository();
		var root = ObjectId.fromString(addFileAndCommit("parent", "original\n", "Base"));
		addFileAndCommit("parent", "intermediate\n", "First parent edit");
		var parent = ObjectId.fromString(addFileAndCommit("parent", "final\n", "Second parent edit"));
		git.checkout().setName(root.name()).call();
		var trunk = ObjectId.fromString(addFileAndCommit("trunk", "updated\n", "Advance trunk"));
		var base = new ComparisonBase(root, true);
		var parentPreview = PullRequestGit.merge(repository, MergeStrategy.REBASE_SOURCE_BRANCH_COMMITS, base,
				parent, trunk, List.of(trunk), user, user, "", null);
		assertNull(parentPreview.failure());

		var landing = parentPreview.commit();
		git.checkout().setName(landing.name()).call();
		var child = ObjectId.fromString(addFileAndCommit("child", "child\n", "Child edit"));
		var result = PullRequestGit.merge(repository, MergeStrategy.REBASE_SOURCE_BRANCH_COMMITS, base,
				child, landing, List.of(parent), user, user, "", null);

		assertNull(result.failure());
		assertEquals(child, result.commit());
	}

	@Test
	void rebaseSkipsPatchAlreadyAppliedAtDestination() throws Exception {
		var repository = git.getRepository();
		var root = ObjectId.fromString(addFileAndCommit("file", "original\n", "Base"));
		var source = ObjectId.fromString(addFileAndCommit("file", "updated\n", "Source patch"));
		var destination = writeCommit(source, "Target independently applied the same patch", root);

		var result = PullRequestGit.merge(repository, MergeStrategy.REBASE_SOURCE_BRANCH_COMMITS, new ComparisonBase(root, true),
				source, destination, List.of(destination), user, user, "", null);

		assertNull(result.failure());
		assertEquals(destination, result.commit());
	}

	@Test
	void resetDoesNotFastForwardAcrossChangesRemovedFromTheTarget() throws Exception {
		var repo = git.getRepository();
		var landing = ObjectId.fromString(addFileAndCommit("base", "base", "Base"));
		var formerTarget = ObjectId.fromString(addFileAndCommit("removed", "old", "Old target"));
		var head = ObjectId.fromString(addFileAndCommit("feature", "new", "Feature"));
		var tips = List.of(formerTarget, landing);
		var base = PullRequestGit.getComparisonBase(repo, head, landing, tips, mock(ComparisonBase.Cache.class));
		assertEquals(formerTarget, base.commit());
		for (var strategy : MergeStrategy.values()) {
			var result = PullRequestGit.merge(repo, strategy, base, head, landing, tips, user, user, "Land", null);
			assertNull(result.failure());
			assertEquals(List.of("feature"), List.copyOf(GitUtils.getChangedFiles(repo, landing, result.commit())));
			try (var walk = new RevWalk(repo)) {
				var commit = walk.parseCommit(result.commit());
				assertEquals(landing, commit.getParent(0));
				if (strategy == MergeStrategy.CREATE_MERGE_COMMIT || strategy == MergeStrategy.CREATE_MERGE_COMMIT_IF_NECESSARY)
					assertEquals(head, commit.getParent(1));
				else
					assertEquals(1, commit.getParentCount());
			}
		}
	}

	@Test
	void sourceTreeCheckRejectsConflictingTargetReset() throws Exception {
		var repository = git.getRepository();
		var target = ObjectId.fromString(addFileAndCommit("base", "base", "Base"));
		var formerTarget = ObjectId.fromString(addFileAndCommit("file", "target", "Old target"));
		var source = ObjectId.fromString(addFileAndCommit("file", "source", "Edit file removed by reset"));

		assertFalse(PullRequestGit.isSourceTreeUpToDate(repository, formerTarget, source, target));
		var result = PullRequestGit.merge(repository, MergeStrategy.REBASE_SOURCE_BRANCH_COMMITS,
				new ComparisonBase(formerTarget, true), source, target, List.of(formerTarget), user, user, "", null);
		assertEquals(PullRequestMergeResult.Cause.REPLAY_CONFLICT, result.failure().cause());
	}

	@Test
	void conflictingBasesPreferTheCurrentTargetsBaseAndVerifyTheCacheObject() throws Exception {
		var repo = git.getRepository();
		var root = ObjectId.fromString(addFileAndCommit("file", "base", "Base"));
		var left = ObjectId.fromString(addFileAndCommit("file", "left", "Left"));
		git.checkout().setName(root.name()).call();
		var right = ObjectId.fromString(addFileAndCommit("file", "right", "Right"));
		var head = writeCommit(left, "Head", left, right);
		var projects = mock(ProjectService.class);
		when(projects.getInfoDir(1L)).thenReturn(gitDir);
		var infoService = new DefaultPullRequestInfoService(projects, null, null, null, null);
		var cache = spy(infoService.getComparisonBaseCache(1L));
		try {
			var sorted = List.of(left, right).stream().sorted().toList();
			cache.put(sorted, left, new ComparisonBase(ObjectId.zeroId(), true, true));
			var base = PullRequestGit.getComparisonBase(repo, head, left, List.of(right), cache);
			assertFalse(base.clean());
			assertTrue(base.synthetic());
			assertTrue(GitUtils.getChangedFiles(repo, left, base.commit()).isEmpty());
			assertEquals(base, cache.get(sorted, left));
			assertEquals(base, PullRequestGit.getComparisonBase(repo, head, left, List.of(right), cache));
			verify(cache, times(1)).put(sorted, left, base);
			var other = PullRequestGit.getComparisonBase(repo, head, right, List.of(left), cache);
			assertTrue(GitUtils.getChangedFiles(repo, right, other.commit()).isEmpty());
			var preview = PullRequestGit.merge(repo, MergeStrategy.CREATE_MERGE_COMMIT, base, head, left,
					List.of(left, right), user, user, "Merge", null);
			assertEquals(PullRequestMergeResult.Cause.BASE_CONFLICT, preview.failure().cause());
		} finally {
			infoService.on((SystemStopped) null);
		}
	}

	@Test
	void replayPreservesAnEditMadeOnlyInTheMergeCommit() throws Exception {
		var repo = git.getRepository();
		var root = ObjectId.fromString(addFileAndCommit("base", "base", "Base"));
		var left = ObjectId.fromString(addFileAndCommit("left", "left", "Left"));
		git.checkout().setName(root.name()).call();
		var right = ObjectId.fromString(addFileAndCommit("right", "right", "Right"));
		var normal = PullRequestGit.merge(repo, MergeStrategy.CREATE_MERGE_COMMIT, new ComparisonBase(root, true),
				right, left, List.of(), user, user, "Merge", null).commit();
		git.checkout().setName(normal.name()).call();
		var edited = ObjectId.fromString(addFileAndCommit("extra", "resolution", "Resolution"));
		var head = writeCommit(edited, "Record resolution", left, right);
		var result = PullRequestGit.merge(repo, MergeStrategy.REBASE_SOURCE_BRANCH_COMMITS, new ComparisonBase(root, true),
				head, root, List.of(root), user, user, "", null);
		assertNull(result.failure());
		assertTrue(GitUtils.getChangedFiles(repo, head, result.commit()).isEmpty());
		try (var walk = new RevWalk(repo)) {
			var tip = walk.parseCommit(result.commit());
			assertEquals("Record resolution", tip.getFullMessage());
			for (int i = 0; i < 3; i++) {
				assertEquals(1, tip.getParentCount());
				tip = walk.parseCommit(tip.getParent(0));
			}
			assertEquals(root, tip);
		}
	}

	@Test
	void linearRebaseRejectsDeletingAFileIndependentlyAddedOnTarget() throws Exception {
		var base = ObjectId.fromString(addFileAndCommit("base", "base", "Base"));
		var added = ObjectId.fromString(addFileAndCommit("file.txt", "identical", "Add file"));
		removeFileAndCommit("file.txt", "Remove file");
		var source = ObjectId.fromString(addFileAndCommit("feature.java", "feature", "Add feature"));
		var target = writeCommit(added, "Target independently added file", base);

		var result = rebaseOnto(source, target);
		assertNull(result.commit());
		assertEquals(PullRequestMergeResult.Cause.VERIFICATION_MISMATCH, result.failure().cause());
		assertEquals(List.of("file.txt"), result.failure().paths());

		var initialInput = new PullRequestRebase.Input(List.of());
		var rebase = PullRequestGit.rebaseWithResolutions(git.getRepository(), new ComparisonBase(base, true),
				source, target, List.of(target), user, null, "pr-update", initialInput);
		assertEquals(result, rebase.result());
		assertEquals("VERIFICATION_MISMATCH", rebase.unsupported().reason());
	}

	@Test
	void linearRebaseRejectsRevertingATargetEditEvenWhenNoCommitIsSkipped() throws Exception {
		var base = addFileAndCommit("config.properties", "timeout=30\n", "Base");
		addFile("feature.java", "feature");
		addFileAndCommit("config.properties", "timeout=60\n", "Add feature and increase timeout");
		var source = ObjectId.fromString(addFileAndCommit("config.properties", "timeout=30\n", "Restore timeout"));
		git.checkout().setName(base).call();
		var target = ObjectId.fromString(addFileAndCommit("config.properties", "timeout=60\n", "Increase timeout"));

		var result = rebaseOnto(source, target);
		assertNull(result.commit());
		assertEquals(PullRequestMergeResult.Cause.VERIFICATION_MISMATCH, result.failure().cause());
		assertEquals(List.of("config.properties"), result.failure().paths());
	}

	@Test
	void linearRebaseKeepsCleanReplayWhenTheCumulativeMergeConflicts() throws Exception {
		var base = ObjectId.fromString(addFileAndCommit("file", "original", "Base"));
		var first = ObjectId.fromString(addFileAndCommit("file", "intermediate", "First edit"));
		var source = ObjectId.fromString(addFileAndCommit("file", "final", "Second edit"));
		var target = writeCommit(first, "Target independently applied first edit", base);

		var repo = git.getRepository();
		var merge = PullRequestGit.merge(repo, MergeStrategy.CREATE_MERGE_COMMIT, new ComparisonBase(base, true),
				source, target, List.of(target), user, user, "Merge", null);
		assertEquals(PullRequestMergeResult.Cause.MERGE_CONFLICT, merge.failure().cause());
		var result = rebaseOnto(source, target);
		assertNull(result.failure());
		assertEquals(repo.parseCommit(source).getTree(), repo.parseCommit(result.commit()).getTree());
	}

	@Test
	void cumulativeConflictDoesNotHideUnrelatedDeletionDuringCleanReplay() throws Exception {
		var base = addFileAndCommit("a", "base", "Base");
		addFileAndCommit("a", "intermediate", "First edit");
		addFileAndCommit("a", "final", "Second edit");
		addFileAndCommit("b", "identical", "Add b");
		var source = ObjectId.fromString(removeFileAndCommit("b", "Remove b"));
		git.checkout().setName(base).call();
		addFile("a", "intermediate");
		var target = ObjectId.fromString(addFileAndCommit("b", "identical", "Target applies first edit and adds b"));

		var result = rebaseOnto(source, target);
		assertNull(result.commit());
		assertEquals(PullRequestMergeResult.Cause.VERIFICATION_MISMATCH, result.failure().cause());
		assertEquals(List.of("b"), result.failure().paths());
	}

	@Test
	void flatteningAMergeStillRequiresACleanCumulativeMerge() throws Exception {
		var base = ObjectId.fromString(addFileAndCommit("file", "original", "Base"));
		var first = ObjectId.fromString(addFileAndCommit("file", "intermediate", "First edit"));
		var second = ObjectId.fromString(addFileAndCommit("file", "final", "Second edit"));
		var side = writeCommit(base, "Side", base);
		var source = writeCommit(second, "Merge side", second, side);
		var target = writeCommit(first, "Target independently applied first edit", base);

		var result = rebaseOnto(source, target);
		assertNull(result.commit());
		assertEquals(PullRequestMergeResult.Cause.VERIFICATION_CONFLICT, result.failure().cause());
		assertEquals(List.of("file"), result.failure().paths());
	}

	@Test
	void flatteningAMergeChecksTheFinalTreeAgainstTheNetChange() throws Exception {
		var repo = git.getRepository();
		var root = ObjectId.fromString(addFileAndCommit("base", "base", "Base"));
		var added = ObjectId.fromString(addFileAndCommit("file", "identical", "Add file"));
		var reverted = writeCommit(root, "Remove file", added);
		var side = writeCommit(root, "Side", root);
		var head = writeCommit(root, "Merge side", reverted, side);
		var landing = writeCommit(added, "Target independently added file", root);
		var result = PullRequestGit.merge(repo, MergeStrategy.REBASE_SOURCE_BRANCH_COMMITS, new ComparisonBase(root, true),
				head, landing, List.of(landing), user, user, "", null);
		assertNull(result.commit());
		assertEquals(PullRequestMergeResult.Cause.VERIFICATION_MISMATCH, result.failure().cause());
		assertEquals(List.of("file"), result.failure().paths());
		assertEquals(1, result.failure().fileCount());
	}

	@Test
	void failureSamplesCountAllPathsAndKeepCompleteUtf8Names() {
		var paths = new java.util.ArrayList<String>();
		for (int i = 0; i < 30; i++)
			paths.add(i + "/" + "木".repeat(100));
		var failure = PullRequestMergeResult.failed(PullRequestMergeResult.Cause.VERIFICATION_MISMATCH, null, paths).failure();
		assertEquals(30, failure.fileCount());
		assertEquals(13, failure.paths().size());
		assertTrue(paths.containsAll(failure.paths()));
		var shortPaths = paths.stream().map(path -> path.substring(0, path.indexOf('/'))).toList();
		assertEquals(20, PullRequestMergeResult.failed(PullRequestMergeResult.Cause.VERIFICATION_MISMATCH, null, shortPaths).failure().paths().size());
	}

	@Test
	void landsExactPreviewTreesWithLandedParents() throws Exception {
		var repository = git.getRepository();
		var trunk = ObjectId.fromString(addFileAndCommit("base", "base", "Base"));
		var previewTarget = ObjectId.fromString(addFileAndCommit("parent", "parent", "Parent preview"));
		var layer = ObjectId.fromString(addFileAndCommit("child", "child", "Layer change"));
		var preview = writeCommit(layer, "Child preview", previewTarget, layer);
		var merger = new PersonIdent("merger", "merger@example.com");
		var landedTarget = PullRequestGit.materializeMergePreview(repository, MergeStrategy.SQUASH_SOURCE_BRANCH_COMMITS,
				previewTarget, trunk, trunk, previewTarget, merger, "Land parent", null);
		var landed = PullRequestGit.materializeMergePreview(repository, MergeStrategy.CREATE_MERGE_COMMIT,
				preview, previewTarget, landedTarget, layer, merger, "Land child", null);

		try (var walk = new RevWalk(repository)) {
			var commit = walk.parseCommit(landed);
			assertEquals(walk.parseCommit(preview).getTree(), commit.getTree());
			assertEquals(landedTarget, commit.getParent(0));
			assertEquals(layer, commit.getParent(1));
			assertEquals("Land child", commit.getFullMessage());
			assertEquals(merger.getName(), commit.getCommitterIdent().getName());
		}
	}

	@Test
	public void testRebaseWithoutConflicts() throws Exception {
		addFileAndCommit("initial", "", "initial");
		git.checkout().setCreateBranch(true).setName("dev").call();
		addFileAndCommit("dev1", "", "dev1");
		addFileAndCommit("dev2", "", "dev2");
		git.checkout().setName("main").call();
		addFileAndCommit("main1", "", "main1");
		addFileAndCommit("main2", "", "main2");
		ObjectId mainId = git.getRepository().resolve("main");
		var result = rebaseOnto(git.getRepository().resolve("dev"), mainId);
		assertNull(result.failure());
		ObjectId newCommitId = result.commit();
		try (	RevWalk revWalk = new RevWalk(git.getRepository());
				TreeWalk treeWalk = new TreeWalk(git.getRepository())) {
			RevCommit newCommit = revWalk.parseCommit(newCommitId);
			treeWalk.addTree(newCommit.getTree());
			Set<String> files = new HashSet<>();
			while (treeWalk.next()) {
				files.add(treeWalk.getPathString());
			}
			assertEquals(Sets.newHashSet("initial", "dev1", "dev2", "main1", "main2"), files);
			assertEquals("dev2", newCommit.getFullMessage());
			assertEquals(1, newCommit.getParentCount());

			treeWalk.reset();
			newCommit = revWalk.parseCommit(newCommit.getParent(0));
			treeWalk.addTree(newCommit.getTree());
			files = new HashSet<>();
			while (treeWalk.next()) {
				files.add(treeWalk.getPathString());
			}
			assertEquals(Sets.newHashSet("initial", "dev1", "main1", "main2"), files);
			assertEquals("dev1", newCommit.getFullMessage());
			assertEquals(1, newCommit.getParentCount());

			assertEquals(mainId, newCommit.getParent(0));
		}
	}

	@Test
	public void testRebaseWithoutChange() throws Exception {
		addFileAndCommit("initial", "", "initial");
		git.checkout().setCreateBranch(true).setName("dev").call();
		String commitHash1 = addFileAndCommit("dev1", "", "dev1");
		String commitHash2 = addFileAndCommit("dev2", "", "dev2");
		ObjectId mainId = git.getRepository().resolve("main");
		var result = rebaseOnto(git.getRepository().resolve("dev"), mainId);
		assertNull(result.failure());
		ObjectId newCommitId = result.commit();
		try (	RevWalk revWalk = new RevWalk(git.getRepository())) {
			assertEquals(commitHash2, newCommitId.name());
			assertEquals(commitHash1, revWalk.parseCommit(newCommitId).getParent(0).name());
		}
	}

	@Test
	public void testRebaseWithConflicts() throws Exception {
		addFileAndCommit("initial", "", "initial");
		git.checkout().setCreateBranch(true).setName("dev").call();
		addFileAndCommit("dev1", "", "dev1");
		addFileAndCommit("conflict", "1", "dev2");
		git.checkout().setName("main").call();
		addFileAndCommit("main1", "", "main1");
		addFileAndCommit("conflict", "2", "main2");
		var result = rebaseOnto(git.getRepository().resolve("dev"), git.getRepository().resolve("main"));
		assertNull(result.commit());
		assertEquals(PullRequestMergeResult.Cause.REPLAY_CONFLICT, result.failure().cause());
	}

	@Test
	public void testRebaseWithEmptyCommit() throws Exception {
		addFileAndCommit("initial", "", "initial");
		git.checkout().setCreateBranch(true).setName("dev").call();
		addFileAndCommit("dev1", "", "dev1");
		git.commit().setAllowEmpty(true).setMessage("empty").call();
		addFileAndCommit("dev2", "", "dev2");
		git.checkout().setName("main").call();
		addFileAndCommit("main1", "", "main1");
		addFileAndCommit("main2", "", "main2");
		ObjectId mainId = git.getRepository().resolve("main");
		var result = rebaseOnto(git.getRepository().resolve("dev"), mainId);
		assertNull(result.failure());
		ObjectId newCommitId = result.commit();
		try (	RevWalk revWalk = new RevWalk(git.getRepository());
				TreeWalk treeWalk = new TreeWalk(git.getRepository())) {
			RevCommit newCommit = revWalk.parseCommit(newCommitId);
			treeWalk.addTree(newCommit.getTree());
			Set<String> files = new HashSet<>();
			while (treeWalk.next()) {
				files.add(treeWalk.getPathString());
			}
			assertEquals(Sets.newHashSet("initial", "dev1", "dev2", "main1", "main2"), files);
			assertEquals("dev2", newCommit.getFullMessage());
			assertEquals(1, newCommit.getParentCount());

			treeWalk.reset();
			newCommit = revWalk.parseCommit(newCommit.getParent(0));
			treeWalk.addTree(newCommit.getTree());
			files = new HashSet<>();
			while (treeWalk.next()) {
				files.add(treeWalk.getPathString());
			}
			assertEquals(Sets.newHashSet("initial", "dev1", "main1", "main2"), files);
			assertEquals("dev1", newCommit.getFullMessage());
			assertEquals(1, newCommit.getParentCount());

			assertEquals(mainId, newCommit.getParent(0));
		}
	}
}
