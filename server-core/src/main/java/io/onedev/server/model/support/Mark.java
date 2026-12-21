package io.onedev.server.model.support;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.builder.EqualsBuilder;
import org.apache.commons.lang3.builder.HashCodeBuilder;
import org.eclipse.jgit.lib.ObjectId;

import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.OneDev;
import io.onedev.server.git.Blob;
import io.onedev.server.git.BlobIdent;
import io.onedev.server.git.service.GitService;
import io.onedev.server.model.Project;
import io.onedev.server.util.diff.DiffUtils;
import io.onedev.server.util.diff.WhitespaceOption;

@Embeddable
public class Mark implements Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

	public static final String PROP_COMMIT_HASH = "commitHash";
	
	public static final String PROP_PATH = "path";
	
	@Column(nullable=false)
	private String commitHash;

	@Column(nullable=false)
	private String path;
	
	@Column(nullable=false)
	private PlanarRange range;

	public String getCommitHash() {
		return commitHash;
	}

	public void setCommitHash(String commitHash) {
		this.commitHash = commitHash;
	}

	public ObjectId getCommitId() {
		return ObjectId.fromString(commitHash);
	}

	public String getPath() {
		return path;
	}

	public void setPath(String path) {
		this.path = path;
	}

	public PlanarRange getRange() {
		return range;
	}

	public void setRange(PlanarRange range) {
		this.range = range;
	}

	public static Mark of(String commitHash, String path, PlanarRange range) {
		var  mark = new Mark();
		mark.setCommitHash(commitHash);
		mark.setPath(path);
		mark.setRange(range);
		return mark;
	}
	
	@Override
	public String toString() {
		return commitHash + "~" + path + "~" + range;
	}

	public BlobIdent getBlobIdent() {
		return new BlobIdent(commitHash, path);
	}

	@Override
	public boolean equals(Object other) {
		if (!(other instanceof Mark))
			return false;
		if (this == other)
			return true;
		Mark otherPos = (Mark) other;
		return new EqualsBuilder()
				.append(commitHash, otherPos.commitHash)
				.append(path, otherPos.path)
				.append(range, otherPos.range)
				.isEquals();
	}

	@Override
	public int hashCode() {
		return new HashCodeBuilder(17, 37)
				.append(commitHash)
				.append(path)
				.append(range)
				.toHashCode();
	}
	
}
