package io.onedev.server.git.pullrequest;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.git.AbstractGitTest;
import io.onedev.server.git.GitUtils;
import io.onedev.server.git.pullrequest.PullRequestRebase.GitFile;
import io.onedev.server.git.pullrequest.PullRequestRebase.Input;
import io.onedev.server.git.pullrequest.PullRequestRebase.Resolution;
import io.onedev.server.util.jackson.ObjectMapperProvider;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class PullRequestRebaseTest extends AbstractGitTest {

	private ObjectId base;
	private ObjectId source;
	private ObjectId target;

	private PullRequestRebase rebaseWithResolutions(Resolution... resolutions) throws Exception {
		return PullRequestGit.rebaseWithResolutions(git.getRepository(), new ComparisonBase(base, true), source,
				target, List.of(target), user, null, "pr-update", new Input(List.of(resolutions)));
	}

	private GitFile file(String text) {
		return new GitFile(0100644, text.getBytes(UTF_8));
	}

	@Test
	void rebasingAStackLayerExcludesTheRewrittenParent() throws Exception {
		var trunk = addFileAndCommit("shared", "base", "Trunk");
		base = ObjectId.fromString(addFileAndCommit("parent", "obsolete", "Old parent"));
		source = ObjectId.fromString(addFileAndCommit("shared", "child", "Child"));
		git.checkout().setName(trunk).call();
		addFile("parent", "current");
		target = ObjectId.fromString(addFileAndCommit("shared", "parent", "Rewritten parent"));

		var repo = git.getRepository();
		var tips = List.of(target, base);
		var comparison = new ComparisonBase(base, true);
		var initialInput = new Input(List.of());
		var conflict = PullRequestGit.rebaseWithResolutions(repo, comparison, source, target, tips, user, null,
				"pr-update", initialInput).conflict();
		assertEquals(source.name(), conflict.commit());
		assertEquals(Set.of("shared"), conflict.files().keySet());
		assertTrue(conflict.changes().isEmpty());

		var resolution = new Resolution(conflict.token(), Map.of("shared", file("resolved")));
		var continuationInput = new Input(List.of(resolution));
		var resolved = PullRequestGit.rebaseWithResolutions(repo, comparison, source, target, tips, user, null,
				"pr-update", continuationInput).result().commit();
		assertEquals(target, repo.parseCommit(resolved).getParent(0));
		assertEquals(Set.of("shared"), Set.copyOf(GitUtils.getChangedFiles(repo, target, resolved)));
	}

	@Test
	void replaysEarlierDecisionsUsingStableTreesAndPreservesCleanChanges() throws Exception {
		addFile("first", "old");
		base = ObjectId.fromString(addFileAndCommit("second", "old", "Base"));
		addFile("clean", "keep");
		var first = ObjectId.fromString(addFileAndCommit("first", "first change", "First"));
		source = ObjectId.fromString(addFileAndCommit("second", "second change", "Second"));
		git.checkout().setName(base.name()).call();
		addFile("first", "target");
		target = ObjectId.fromString(addFileAndCommit("second", "target", "Advance"));

		var conflict = rebaseWithResolutions().conflict();
		assertEquals(first.name(), conflict.commit());
		assertEquals(Set.of("first"), conflict.files().keySet());
		var stages = conflict.files().get("first");
		assertArrayEquals(file("old").content(), stages.base().content());
		assertArrayEquals(file("target").content(), stages.ours().content());
		assertArrayEquals(file("first change").content(), stages.theirs().content());
		assertArrayEquals(file("keep").content(), conflict.changes().get("clean").content());

		var firstResolution = new Resolution(conflict.token(), Map.of("first", file("resolved first")));
		var next = rebaseWithResolutions(firstResolution).conflict();
		assertEquals(source.name(), next.commit());
		assertArrayEquals(file("resolved first").content(), next.changes().get("first").content());
		var secondResolution = new Resolution(next.token(), Map.of("second", file("resolved second")));
		user = new PersonIdent("foo", "foo@example.com", Instant.EPOCH, ZoneOffset.UTC);
		assertThrows(ExplicitException.class, () -> rebaseWithResolutions(secondResolution));
		var changedResolution = new Resolution(firstResolution.token(), Map.of("first", file("different")));
		assertThrows(ExplicitException.class, () -> rebaseWithResolutions(changedResolution, secondResolution));
		assertThrows(ExplicitException.class,
				() -> rebaseWithResolutions(firstResolution, secondResolution, secondResolution));

		var rebase = rebaseWithResolutions(firstResolution, secondResolution);
		assertNull(rebase.conflict());
		var repo = git.getRepository();
		var tip = repo.parseCommit(rebase.result().commit());
		assertEquals("Second", tip.getFullMessage());
		assertEquals(target, repo.parseCommit(tip.getParent(0)).getParent(0));
		addFile("first", "resolved first");
		addFile("second", "resolved second");
		var expected = ObjectId.fromString(addFileAndCommit("clean", "keep", "Expected"));
		assertEquals(repo.parseCommit(expected).getTree(), tip.getTree());
	}

	@Test
	void flattenedRebaseRejectsAnUnresolvableCumulativeConflictBeforeEditing() throws Exception {
		base = ObjectId.fromString(addFileAndCommit("file", "original", "Base"));
		var edit = ObjectId.fromString(addFileAndCommit("file", "source", "Source edit"));
		var side = writeCommit(base, "Side", base);
		source = writeCommit(edit, "Merge side", edit, side);
		git.checkout().setName(base.name()).call();
		target = ObjectId.fromString(addFileAndCommit("file", "target", "Target edit"));

		assertEquals(PullRequestMergeResult.Cause.REPLAY_CONFLICT, rebaseOnto(source, target).failure().cause());
		var rebase = rebaseWithResolutions();
		assertNull(rebase.conflict());
		assertNull(rebase.result().commit());
		assertEquals("VERIFICATION_CONFLICT", rebase.unsupported().reason());
		assertEquals(List.of("file"), rebase.unsupported().paths());
	}

	@Test
	void flattenedRebaseChecksTheBaseBeforeEditingAndTheExactTreeAfterEditing() throws Exception {
		base = ObjectId.fromString(addFileAndCommit("file", "original", "Base"));
		var edit = ObjectId.fromString(addFileAndCommit("file", "temporary", "Temporary edit"));
		var undo = writeCommit(base, "Undo edit", edit);
		var side = writeCommit(base, "Side", base);
		source = writeCommit(base, "Merge side", undo, side);
		git.checkout().setName(base.name()).call();
		target = ObjectId.fromString(addFileAndCommit("file", "target", "Target edit"));

		var unclean = PullRequestGit.rebaseWithResolutions(git.getRepository(), new ComparisonBase(base, false), source,
				target, List.of(target), user, null, "pr-update", new Input(List.of()));
		assertNull(unclean.conflict());
		assertEquals("VERIFICATION_CONFLICT", unclean.unsupported().reason());

		// The source undoes the edit, so a clean cumulative merge keeps the target's content.
		var first = new Resolution(rebaseWithResolutions().conflict().token(), Map.of("file", file("target")));
		var next = rebaseWithResolutions(first).conflict();
		assertEquals(undo.name(), next.commit());
		var wrong = rebaseWithResolutions(first, new Resolution(next.token(), Map.of("file", file("different"))));
		assertNull(wrong.conflict());
		assertEquals("VERIFICATION_MISMATCH", wrong.unsupported().reason());
		assertEquals(List.of("file"), wrong.unsupported().paths());
		var correct = rebaseWithResolutions(first, new Resolution(next.token(), Map.of("file", file("target"))));
		assertEquals(target, correct.result().commit());
	}

	@Test
	void linearRebaseKeepsExplicitResolutionsEvenWhenTheCumulativeMergeIsClean() throws Exception {
		base = ObjectId.fromString(addFileAndCommit("file", "original", "Base"));
		addFileAndCommit("file", "temporary", "Temporary edit");
		source = ObjectId.fromString(addFileAndCommit("file", "original", "Undo edit"));
		git.checkout().setName(base.name()).call();
		target = ObjectId.fromString(addFileAndCommit("file", "target", "Target edit"));

		var first = new Resolution(rebaseWithResolutions().conflict().token(), Map.of("file", file("target")));
		var second = new Resolution(rebaseWithResolutions(first).conflict().token(), Map.of("file", file("resolved")));
		var result = rebaseWithResolutions(first, second).result();
		assertNull(result.failure());
		var repo = git.getRepository();
		var expected = ObjectId.fromString(addFileAndCommit("file", "resolved", "Expected"));
		assertEquals(repo.parseCommit(expected).getTree(), repo.parseCommit(result.commit()).getTree());
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void resolvingOneFileStillDetectsDeletionOfAnIndependentTargetFile(boolean cumulativeConflict) throws Exception {
		base = ObjectId.fromString(addFileAndCommit("a", "base", "Base"));
		addFileAndCommit("a", "temporary", "Temporary edit");
		addFileAndCommit("a", cumulativeConflict ? "source" : "base", "Final edit");
		addFileAndCommit("b", "identical", "Add b");
		source = ObjectId.fromString(removeFileAndCommit("b", "Remove b"));
		git.checkout().setName(base.name()).call();
		addFile("a", "target");
		target = ObjectId.fromString(addFileAndCommit("b", "identical", "Target edits a and independently adds b"));

		var first = new Resolution(rebaseWithResolutions().conflict().token(), Map.of("a", file("target")));
		var second = new Resolution(rebaseWithResolutions(first).conflict().token(), Map.of("a", file("resolved")));
		var rebase = rebaseWithResolutions(first, second);
		assertNull(rebase.result().commit());
		assertNull(rebase.conflict());
		assertEquals("VERIFICATION_MISMATCH", rebase.unsupported().reason());
		assertEquals(List.of("b"), rebase.unsupported().paths());
	}

	@Test
	void rebaseAllowsExplicitDeletionAndRejectsUnexpectedPathsAndModes() throws Exception {
		base = ObjectId.fromString(addFileAndCommit("path", "old", "Base"));
		source = ObjectId.fromString(removeFileAndCommit("path", "Delete"));
		git.checkout().setName(base.name()).call();
		target = ObjectId.fromString(addFileAndCommit("path", "target", "Advance"));
		var conflict = rebaseWithResolutions().conflict();
		assertNull(conflict.files().get("path").theirs());
		assertThrows(ExplicitException.class, () -> rebaseWithResolutions(new Resolution(conflict.token(), Map.of())));
		assertThrows(ExplicitException.class, () -> rebaseWithResolutions(new Resolution(conflict.token(),
				Map.of("path", file("ok"), "extra", file("unexpected")))));
		assertThrows(ExplicitException.class, () -> rebaseWithResolutions(new Resolution(conflict.token(),
				Map.of("path", new GitFile(0120000, new byte[0])))));

		var deletion = new Resolution(conflict.token(), Collections.singletonMap("path", null));
		var rebase = rebaseWithResolutions(deletion);
		var repo = git.getRepository();
		var tip = repo.parseCommit(rebase.result().commit());
		assertEquals(List.of(target), List.of(tip.getParents()));
		assertNull(TreeWalk.forPath(repo, "path", tip.getTree()));
		assertEquals("Delete", tip.getFullMessage());
	}

	@Test
	void reportsDirectoryConflictsWithoutReplacingTheirContents() throws Exception {
		base = ObjectId.fromString(addFileAndCommit("original", "base", "Base"));
		source = ObjectId.fromString(addFileAndCommit("entry", "file", "File"));
		git.checkout().setName(base.name()).call();
		target = ObjectId.fromString(addFileAndCommit("entry/nested", "nested", "Directory"));
		var rebase = rebaseWithResolutions();
		assertNull(rebase.result().commit());
		assertNull(rebase.conflict());
		assertEquals("FILE_DIRECTORY_CONFLICT", rebase.unsupported().reason());
		assertEquals(List.of("entry"), rebase.unsupported().paths());
		assertEquals(1, rebase.unsupported().fileCount());
		assertFalse(rebase.unsupported().message().isBlank());
	}

	@Test
	void jsonDistinguishesEmptyFilesFromExplicitDeletion() throws Exception {
		var mapper = new ObjectMapperProvider(Set.of(), Set.of(), null, Set.of()).get();
		var input = mapper.readValue("""
				{"resolutions":[{"token":"token","files":{
					"empty":{"mode":33188,"content":""},"removed":null
				}}]}
				""", Input.class);
		var files = input.resolutions().get(0).files();
		assertEquals(0, files.get("empty").content().length);
		assertTrue(files.containsKey("removed"));
		assertNull(files.get("removed"));
		assertTrue(mapper.readValue("{}", Input.class).resolutions().isEmpty());
	}
}
