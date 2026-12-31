package io.onedev.server.git.pullrequest;

import io.onedev.server.git.GitUtils;
import io.onedev.server.model.support.pullrequest.MergeStrategy;
import org.bouncycastle.openpgp.PGPSecretKeyRing;
import org.eclipse.jgit.errors.NoMergeBaseException;
import org.eclipse.jgit.lib.CommitBuilder;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.TreeFormatter;
import org.eclipse.jgit.merge.ResolveMerger;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevSort;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.revwalk.filter.RevFilter;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static io.onedev.server.git.pullrequest.PullRequestMergeResult.Cause.*;
import static io.onedev.server.git.pullrequest.PullRequestMergeResult.failed;
import static org.eclipse.jgit.merge.MergeStrategy.RECURSIVE;

/** Repository-local Git operations for pull request comparison, preview, and landing. */
public final class PullRequestGit {

	private PullRequestGit() {
	}

	/**
	 * Find the comparison base using the current target and target tips recorded by the pull request.
	 */
	public static @Nullable ComparisonBase getComparisonBase(Repository repository, ObjectId source,
			ObjectId target, Collection<ObjectId> recordedTips, ComparisonBase.Cache cache) throws IOException {
		try (var walk = new RevWalk(repository)) {
			var tips = new HashSet<>(recordedTips);
			var candidates = new TreeSet<ObjectId>();
			var currentBases = getBestMergeBases(walk, source, target);
			candidates.addAll(currentBases);
			tips.remove(target);
			for (var tip : tips)
				candidates.addAll(getBestMergeBases(walk, source, tip));
			if (candidates.isEmpty())
				return null;
			var surviving = new ArrayList<>(candidates);
			for (var candidate : candidates) {
				for (var other : candidates) {
					if (!candidate.equals(other) && walk.isMergedInto(walk.parseCommit(candidate), walk.parseCommit(other))) {
						surviving.remove(candidate);
						break;
					}
				}
			}
			if (surviving.size() == 1)
				return new ComparisonBase(surviving.get(0), true);
			var preferred = currentBases.stream()
					.filter(surviving::contains)
					.findFirst()
					.orElse(currentBases.isEmpty() ? surviving.get(0) : currentBases.get(0));
			var cached = cache.get(surviving, preferred);
			if (cached != null && repository.getObjectDatabase().has(cached.commit()))
				return cached;
			try (var inserter = repository.newObjectInserter()) {
				var preferredCommit = walk.parseCommit(preferred);
				var conflicts = new HashSet<String>();
				var combined = combineMergeBases(repository, walk, inserter, surviving, preferredCommit, conflicts);
				var base = new ComparisonBase(combined, conflicts.isEmpty(), true);
				cache.put(surviving, preferred, base);
				return base;
			}
		}
	}

	/**
	 * Replay the previously reviewed tree onto the new target base. For conflicting paths
	 * keep the previous version so the reviewer can see the actual resolution.
	 */
	public static ComparisonBase getIncrementalComparisonBase(Repository repository, ObjectId oldBase, ObjectId oldHead,
			ObjectId newBase, ComparisonBase.Cache cache) throws IOException {
		var bases = List.of(oldBase, newBase);
		var cached = cache.get(bases, oldHead);
		if (cached != null && repository.getObjectDatabase().has(cached.commit()))
			return cached;
		try (var walk = new RevWalk(repository); var inserter = repository.newObjectInserter()) {
			var previous = walk.parseCommit(oldHead);
			var conflicts = new HashSet<String>();
			var tree = GitUtils.mergeTree(repository, inserter, oldBase, newBase, oldHead, previous, conflicts);
			var commit = insertCommit(inserter, tree, List.of(newBase), previous.getAuthorIdent(),
					previous.getCommitterIdent(), "Pull request update comparison base", null);
			inserter.flush();
			var base = new ComparisonBase(commit, conflicts.isEmpty(), true);
			cache.put(bases, oldHead, base);
			return base;
		}
	}

	private static List<ObjectId> getBestMergeBases(RevWalk walk, ObjectId left, ObjectId right) throws IOException {
		walk.reset();
		walk.setRevFilter(RevFilter.MERGE_BASE);
		walk.markStart(walk.parseCommit(left));
		walk.markStart(walk.parseCommit(right));
		var bases = new ArrayList<ObjectId>();
		for (var base : walk)
			bases.add(base.copy());
		bases.sort(ObjectId::compareTo);
		return bases;
	}

	private static ObjectId combineMergeBases(Repository repository, RevWalk walk, ObjectInserter inserter,
			List<ObjectId> bases, RevCommit preferred, Set<String> conflicts) throws IOException {
		if (bases.isEmpty()) {
			var emptyTree = inserter.insert(new TreeFormatter());
			inserter.flush();
			return emptyTree;
		}
		var combined = bases.get(0);
		for (int i = 1; i < bases.size(); i++) {
			var next = bases.get(i);
			// A pair of candidates can itself have multiple best bases.
			var ancestors = getBestMergeBases(walk, combined, next);
			var ancestor = combineMergeBases(repository, walk, inserter, ancestors, preferred, conflicts);
			var stepConflicts = new HashSet<String>();
			var tree = GitUtils.mergeTree(repository, inserter, ancestor, combined, next, preferred, stepConflicts);
			conflicts.addAll(stepConflicts);
			combined = insertCommit(inserter, tree, bases.subList(0, i + 1), preferred.getAuthorIdent(),
					preferred.getCommitterIdent(), "Pull request comparison base", null);
			inserter.flush();
		}
		return combined;
	}

	public static PullRequestMergeResult merge(Repository repository, MergeStrategy strategy, ComparisonBase base,
			ObjectId source, ObjectId destination, Collection<ObjectId> excluded, PersonIdent author,
			PersonIdent committer, String message, @Nullable PGPSecretKeyRing signingKey) throws IOException {
		try (var walk = new RevWalk(repository); var inserter = repository.newObjectInserter()) {
			var head = walk.parseCommit(source);
			var landing = walk.parseCommit(destination);
			if (strategy == MergeStrategy.REBASE_SOURCE_BRANCH_COMMITS)
				return rebase(repository, walk, inserter, base, head, landing, excluded, committer, signingKey, null);
			if (!base.clean())
				return failed(BASE_CONFLICT, null, List.of());
			var merger = newMergerWithBase(repository, base.commit());
			if (!merger.merge(landing, head))
				return failed(MERGE_CONFLICT, null, merger.getUnmergedPaths());
			var tree = merger.getResultTreeId();
			boolean squash = strategy == MergeStrategy.SQUASH_SOURCE_BRANCH_COMMITS;
			if (tree.equals(head.getTree())) {
				if (strategy == MergeStrategy.CREATE_MERGE_COMMIT_IF_NECESSARY && walk.isMergedInto(landing, head))
					return new PullRequestMergeResult(source, null);
				if (squash && canReuseSquashCommit(head, landing, tree, author, committer, message))
					return new PullRequestMergeResult(source, null);
			}
			var parents = squash ? List.of(destination) : List.of(destination, source);
			var result = insertCommit(inserter, tree, parents, author, committer, message, signingKey);
			inserter.flush();
			return new PullRequestMergeResult(result, null);
		}
	}

	public static PullRequestRebase rebaseWithResolutions(Repository repository, ComparisonBase base, ObjectId source,
			ObjectId target, Collection<ObjectId> excludedTargetTips, PersonIdent committer,
			@Nullable PGPSecretKeyRing signingKey, String tokenContext, PullRequestRebase.Input input)
			throws IOException {
		var resolver = new RebaseConflictResolver(repository, target, tokenContext, input.resolutions());
		try (var walk = new RevWalk(repository); var inserter = repository.newObjectInserter()) {
			return resolver.finish(rebase(repository, walk, inserter, base, walk.parseCommit(source),
					walk.parseCommit(target), excludedTargetTips, committer, signingKey, resolver));
		}
	}

	public static boolean isSourceTreeUpToDate(Repository repository, ObjectId base, ObjectId source,
			ObjectId target) throws IOException {
		try (var walk = new RevWalk(repository)) {
			var head = walk.parseCommit(source);
			var merger = newMergerWithBase(repository, base);
			return merger.merge(target, head) && merger.getResultTreeId().equals(head.getTree());
		}
	}

	private static boolean canReuseSquashCommit(RevCommit head, ObjectId destination, ObjectId tree, PersonIdent author,
			PersonIdent committer, String message) {
		return head.getParentCount() == 1 && head.getParent(0).equals(destination) && head.getTree().equals(tree)
				&& sameNameAndEmail(head.getAuthorIdent(), author) && sameNameAndEmail(head.getCommitterIdent(), committer)
				&& head.getFullMessage().equals(message);
	}

	private static boolean sameNameAndEmail(PersonIdent first, PersonIdent second) {
		return first.getName().equals(second.getName()) && first.getEmailAddress().equals(second.getEmailAddress());
	}

	private static ResolveMerger newMergerWithBase(Repository repository, ObjectId base) throws IOException {
		var merger = (ResolveMerger) RECURSIVE.newMerger(repository, true);
		merger.setBase(base);
		return merger;
	}

	private static @Nullable ObjectId mergeReplayTree(ResolveMerger merger, @Nullable RebaseConflictResolver resolver,
			ObjectInserter inserter, ObjectId base, RevCommit ours, RevCommit theirs) throws IOException {
		if (resolver != null)
			return resolver.merge(merger, inserter, base, ours, theirs);
		return merger.merge(ours, theirs) ? merger.getResultTreeId() : null;
	}

	private static PullRequestMergeResult rebase(Repository repository, RevWalk walk, ObjectInserter inserter,
			ComparisonBase base, RevCommit source, RevCommit destination, Collection<ObjectId> excluded,
			PersonIdent committer, @Nullable PGPSecretKeyRing signingKey,
			@Nullable RebaseConflictResolver resolver) throws IOException {
		walk.sort(RevSort.TOPO);
		walk.sort(RevSort.REVERSE, true);
		walk.markStart(source);
		walk.markUninteresting(destination);
		for (var tip : excluded)
			walk.markUninteresting(walk.parseCommit(tip));
		var commits = new ArrayList<RevCommit>();
		var reconstructedMergeTrees = new HashMap<ObjectId, ObjectId>();
		for (var commit : walk) {
			commits.add(commit);
			if (commit.getParentCount() > 2)
				return failed(UNSUPPORTED_MERGE, commit.copy(), List.of());
			if (commit.getParentCount() == 2) {
				var merger = (ResolveMerger) RECURSIVE.newMerger(repository, true);
				var first = commit.getParent(0);
				var second = commit.getParent(1);
				try {
					if (!merger.merge(first, second))
						return failed(ORIGINAL_MERGE_CONFLICT, commit.copy(), merger.getUnmergedPaths());
				} catch (NoMergeBaseException e) {
					// JGit discards the conflicting paths when recursive base construction fails.
					try (var baseWalk = new RevWalk(repository)) {
						var conflicts = new HashSet<String>();
						var ancestor = combineMergeBases(repository, baseWalk, inserter,
								getBestMergeBases(baseWalk, first, second), baseWalk.parseCommit(first), conflicts);
						if (!conflicts.isEmpty())
							return failed(ORIGINAL_MERGE_CONFLICT, commit.copy(), conflicts);
						merger = newMergerWithBase(repository, ancestor);
						if (!merger.merge(first, second))
							return failed(ORIGINAL_MERGE_CONFLICT, commit.copy(), merger.getUnmergedPaths());
					}
				}
				reconstructedMergeTrees.put(commit, merger.getResultTreeId());
			}
		}

		boolean hasMergeCommits = !reconstructedMergeTrees.isEmpty();
		PullRequestMergeResult replayConflict = null;
		var tip = destination;
		for (var commit : commits) {
			ObjectId patchBase = reconstructedMergeTrees.get(commit);
			if (patchBase != null) {
				if (patchBase.equals(commit.getTree()))
					continue;
			} else if (commit.getParentCount() == 0) {
				patchBase = inserter.insert(new TreeFormatter());
				inserter.flush();
			} else {
				patchBase = commit.getParent(0);
				if (tip.equals(patchBase)) {
					tip = commit;
					continue;
				}
			}
			var merger = newMergerWithBase(repository, patchBase);
			var tree = mergeReplayTree(merger, resolver, inserter, patchBase, tip, commit);
			if (tree == null) {
				replayConflict = failed(REPLAY_CONFLICT, null, merger.getUnmergedPaths());
				if (!hasMergeCommits || resolver == null || !resolver.hasEditableConflict())
					return replayConflict;
				// Before offering edits, verify that the original tips can merge cleanly.
				break;
			}
			if (tree.equals(tip.getTree()))
				continue;
			var replayed = insertCommit(inserter, tree, List.of(tip), commit.getAuthorIdent(),
					committer, commit.getFullMessage(), signingKey);
			inserter.flush();
			tip = walk.parseCommit(replayed);
		}
		var result = replayConflict != null ? replayConflict : new PullRequestMergeResult(tip.copy(), null);
		if (!base.clean())
			return hasMergeCommits ? failed(VERIFICATION_CONFLICT, null, List.of()) : result;
		if (!hasMergeCommits) {
			// A fast-forward from the comparison base or a single replay using that base already gives the expected tree.
			if (destination.equals(base.commit()) && tip.equals(source))
				return result;
			if (commits.size() == 1 && source.getParentCount() == 1 && source.getParent(0).equals(base.commit()))
				return result;
		}

		// Use the replayed tip for paths the cumulative merge cannot resolve. Flattened merges
		// still require a clean cumulative merge and an exact match.
		var conflicts = new HashSet<String>();
		var expectedTree = GitUtils.mergeTree(repository, inserter, base.commit(), destination, source, tip, conflicts);
		inserter.flush();
		if (hasMergeCommits && !conflicts.isEmpty())
			return failed(VERIFICATION_CONFLICT, null, conflicts);
		if (replayConflict != null)
			return replayConflict;
		if (!expectedTree.equals(tip.getTree())) {
			var differences = GitUtils.getChangedFilesBetweenTrees(repository, expectedTree, tip.getTree());
			if (!hasMergeCommits && resolver != null)
				differences.removeIf(resolver::wasResolved);
			if (!differences.isEmpty())
				return failed(VERIFICATION_MISMATCH, null, differences);
		}
		return result;
	}

	/** Materialize the preview's tree and history on the landed target without publishing any refs. */
	public static ObjectId materializeMergePreview(Repository repository, MergeStrategy strategy, ObjectId preview,
			ObjectId previewTarget, ObjectId landedTarget, ObjectId source, PersonIdent committer,
			@Nullable String commitMessage, @Nullable PGPSecretKeyRing signingKey) {
		if (preview.equals(previewTarget))
			return landedTarget;
		try (var walk = new RevWalk(repository); var inserter = repository.newObjectInserter()) {
			var tip = walk.parseCommit(preview);
			if (strategy != MergeStrategy.REBASE_SOURCE_BRANCH_COMMITS) {
				// Squash keeps the preview author. A two-parent merge keeps the original source parent.
				boolean squash = strategy == MergeStrategy.SQUASH_SOURCE_BRANCH_COMMITS;
				var landedAuthor = squash ? tip.getAuthorIdent() : committer;
				if (squash && canReuseSquashCommit(walk.parseCommit(source), landedTarget, tip.getTree(),
						landedAuthor, committer, commitMessage) && signingKey == null)
					return source;
				var parents = squash ? List.of(landedTarget) : List.of(landedTarget, source);
				var amended = insertCommit(inserter, tip.getTree(), parents, landedAuthor, committer,
						commitMessage, signingKey);
				inserter.flush();
				return amended;
			}
			walk.sort(RevSort.TOPO);
			walk.sort(RevSort.REVERSE, true);
			walk.markStart(tip);
			walk.markUninteresting(walk.parseCommit(previewTarget));

			var landed = landedTarget;
			try (var ancestryWalk = new RevWalk(repository)) {
				for (var commit : walk) {
					if (commit.getParent(0).equals(landed) && GitUtils.isMergedInto(ancestryWalk, commit, source))
						landed = commit.copy();
					else
						landed = insertCommit(inserter, commit.getTree(), List.of(landed), commit.getAuthorIdent(),
								committer, commit.getFullMessage(), signingKey);
				}
			}
			inserter.flush();
			return landed;
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	private static ObjectId insertCommit(ObjectInserter inserter, ObjectId tree, Collection<ObjectId> parents,
			PersonIdent author, PersonIdent committer, String message,
			@Nullable PGPSecretKeyRing signingKey) throws IOException {
		var builder = new CommitBuilder();
		builder.setTreeId(tree);
		builder.setParentIds(List.copyOf(parents));
		builder.setAuthor(author);
		builder.setCommitter(committer);
		builder.setMessage(message);
		if (signingKey != null)
			GitUtils.sign(builder, signingKey);
		return inserter.insert(builder);
	}
}
