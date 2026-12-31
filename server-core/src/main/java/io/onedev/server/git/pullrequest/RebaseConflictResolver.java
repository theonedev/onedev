package io.onedev.server.git.pullrequest;

import com.google.common.hash.Hashing;
import io.onedev.server.exception.BadRequestException;
import io.onedev.server.exception.NotAcceptableException;
import io.onedev.server.git.pullrequest.PullRequestRebase.Conflict;
import io.onedev.server.git.pullrequest.PullRequestRebase.FileStages;
import io.onedev.server.git.pullrequest.PullRequestRebase.GitFile;
import io.onedev.server.git.pullrequest.PullRequestRebase.Resolution;
import io.onedev.server.git.pullrequest.PullRequestRebase.Unsupported;
import org.eclipse.jgit.dircache.DirCache;
import org.eclipse.jgit.dircache.DirCacheEntry;
import org.eclipse.jgit.dircache.DirCacheIterator;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.merge.ResolveMerger;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.TreeFilter;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Lives for one calculation on the project server. Only the client retains earlier decisions. */
final class RebaseConflictResolver {

	private static final int MAX_RESOLUTION_BYTES = 16 * 1024 * 1024;

	private final Repository repository;
	private final ObjectId targetHead;
	private final String tokenContext;
	private final Iterator<Resolution> resolutions;
	private final Set<String> resolvedPaths = new HashSet<>();

	private int remainingBytes = MAX_RESOLUTION_BYTES;
	private @Nullable Conflict conflict;
	private @Nullable Unsupported unsupported;

	RebaseConflictResolver(Repository repository, ObjectId targetHead, String tokenContext,
						   List<Resolution> resolutions) {
		this.repository = repository;
		this.targetHead = targetHead;
		this.tokenContext = tokenContext;
		this.resolutions = resolutions.iterator();
	}

	boolean wasResolved(String path) {
		return resolvedPaths.contains(path);
	}

	boolean hasEditableConflict() {
		return conflict != null;
	}

	PullRequestRebase finish(PullRequestMergeResult result) {
		if (resolutions.hasNext())
			throw new NotAcceptableException("Unexpected or stale conflict resolution. Restart resolution.");
		var failure = result.failure();
		var editableConflict = failure != null && failure.cause() == PullRequestMergeResult.Cause.REPLAY_CONFLICT
				? conflict : null;
		if (editableConflict == null && unsupported == null && failure != null)
			unsupported = Unsupported.from(failure);
		return new PullRequestRebase(result, editableConflict, unsupported);
	}

	@Nullable ObjectId merge(ResolveMerger merger, ObjectInserter inserter, ObjectId base,
							 RevCommit ours, RevCommit theirs) throws IOException {
		var index = DirCache.newInCore();
		merger.setDirCache(index);
		merger.setObjectInserter(inserter);
		boolean clean = merger.merge(false, ours, theirs);
		inserter.flush();
		if (clean)
			return merger.getResultTreeId();
		if (merger.failed() || merger.getUnmergedPaths().isEmpty())
			return null;

		try {
			return resolveOrReportConflicts(index, new HashSet<>(merger.getUnmergedPaths()), inserter, base, ours, theirs);
		} catch (UnsupportedFileException e) {
			unsupported = e.failure;
			return null;
		}
	}

	private @Nullable ObjectId resolveOrReportConflicts(DirCache index, Set<String> unmergedPaths,
			ObjectInserter inserter, ObjectId base, RevCommit ours, RevCommit theirs) throws IOException {
		// The committer timestamp and signature can change on replay. Bind to the tree instead.
		var token = Hashing.sha256().newHasher().putUnencodedChars(tokenContext)
				.putUnencodedChars(base.name()).putUnencodedChars(ours.getTree().name())
				.putUnencodedChars(theirs.name()).hash().toString();
		var resolution = resolutions.hasNext() ? resolutions.next() : null;
		if (resolution != null) {
			if (!token.equals(resolution.token()))
				throw new NotAcceptableException("Conflict inputs changed. Restart resolution.");
			if (resolution.files() == null || !unmergedPaths.equals(resolution.files().keySet()))
				throw new BadRequestException("Supply exactly the conflicting paths for this step");
		}

		var files = new LinkedHashMap<String, FileStages>();
		var builder = index.builder();
		for (int i = 0; i < index.getEntryCount(); i = index.nextEntry(i)) {
			var entry = index.getEntry(i);
			if (entry.getStage() == 0) {
				builder.add(entry);
				continue;
			}
			String path = entry.getPathString();
			if (!unmergedPaths.remove(path))
				throw new UnsupportedFileException("UNSUPPORTED_INDEX",
						"Unable to reconstruct the conflicting index.", path);
			var stages = new DirCacheEntry[4];
			for (int j = i; j < index.nextEntry(i); j++) {
				var stage = index.getEntry(j);
				checkFileMode(stage.getRawMode(), path);
				stages[stage.getStage()] = stage;
			}
			// A missing side can also mean a directory. Never replace an entire subtree.
			if (stages[2] == null || stages[3] == null) {
				var side = stages[2] == null ? ours : theirs;
				try (var walk = TreeWalk.forPath(repository, path, side.getTree())) {
					if (walk != null)
						throw new UnsupportedFileException("FILE_DIRECTORY_CONFLICT",
								"One side has a file and the other a directory.", path);
				}
			}
			if (resolution == null) {
				files.put(path, new FileStages(readFile(stages[1]), readFile(stages[2]), readFile(stages[3])));
			} else if (resolution.files().get(path) != null) {
				builder.add(createResolvedEntry(inserter, entry, resolution.files().get(path)));
			}
		}
		if (!unmergedPaths.isEmpty())
			throw new UnsupportedFileException("UNSUPPORTED_INDEX",
					"Unable to reconstruct the conflicting index.", unmergedPaths.iterator().next());
		builder.finish();
		if (resolution == null) {
			conflict = new Conflict(token, theirs.name(), files, collectNonConflictingChanges(index, files.keySet()));
			return null;
		}
		resolvedPaths.addAll(resolution.files().keySet());
		var tree = index.writeTree(inserter);
		inserter.flush();
		return tree;
	}

	private DirCacheEntry createResolvedEntry(ObjectInserter inserter, DirCacheEntry entry, GitFile file)
			throws IOException {
		if (!isRegularFile(file.mode()))
			throw new NotAcceptableException("Only regular files can be resolved. Resolve locally at " + entry.getPathString());
		if (file.content() == null)
			throw new BadRequestException("Missing resolved content for " + entry.getPathString());
		if (file.content().length > remainingBytes)
			throw new NotAcceptableException("Conflict resolution exceeds 16 MiB. Resolve locally.");
		remainingBytes -= file.content().length;
		var resolved = new DirCacheEntry(entry.getRawPath());
		resolved.setFileMode(FileMode.fromBits(file.mode()));
		resolved.setObjectId(inserter.insert(Constants.OBJ_BLOB, file.content()));
		return resolved;
	}

	private @Nullable GitFile readFile(@Nullable DirCacheEntry entry) throws IOException {
		return entry != null ? readFile(entry.getRawMode(), entry.getObjectId(), entry.getPathString()) : null;
	}

	private Map<String, GitFile> collectNonConflictingChanges(DirCache index, Set<String> conflicts) throws IOException {
		var changes = new LinkedHashMap<String, GitFile>();
		try (var walk = new TreeWalk(repository)) {
			walk.addTree(repository.parseCommit(targetHead).getTree());
			walk.addTree(new DirCacheIterator(index));
			walk.setRecursive(true);
			walk.setFilter(TreeFilter.ANY_DIFF);
			while (walk.next()) {
				var path = walk.getPathString();
				if (!conflicts.contains(path)) {
					int mode = walk.getRawMode(1);
					if (mode != 0)
						checkFileMode(mode, path);
					changes.put(path, mode == 0 ? null : readFile(mode, walk.getObjectId(1), path));
				}
			}
		}
		return changes;
	}

	private static boolean isRegularFile(int mode) {
		return mode == FileMode.REGULAR_FILE.getBits() || mode == FileMode.EXECUTABLE_FILE.getBits();
	}

	private static void checkFileMode(int mode, String path) {
		if (!isRegularFile(mode))
			throw new UnsupportedFileException("UNSUPPORTED_FILE_MODE", "Only regular files can be resolved.", path);
	}

	private GitFile readFile(int mode, ObjectId id, String path) throws IOException {
		var blob = repository.open(id, Constants.OBJ_BLOB);
		if (blob.getSize() > remainingBytes)
			throw new UnsupportedFileException("RESOLUTION_TOO_LARGE", "Conflict resolution exceeds 16 MiB.", path);
		remainingBytes -= (int) blob.getSize();
		return new GitFile(mode, blob.getBytes());
	}

	private static class UnsupportedFileException extends RuntimeException {
		final Unsupported failure;

		UnsupportedFileException(String reason, String message, String path) {
			failure = new Unsupported(reason, message, 1, List.of(path), null);
		}
	}
}
