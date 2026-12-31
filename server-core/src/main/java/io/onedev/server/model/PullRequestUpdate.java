package io.onedev.server.model;

import jakarta.persistence.*;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.revwalk.RevCommit;
import org.jspecify.annotations.Nullable;
import io.onedev.server.OneDev;
import io.onedev.server.git.pullrequest.ComparisonBase;
import io.onedev.server.git.service.GitService;

import java.io.Serial;
import java.util.Date;
import java.util.List;
import java.util.Objects;

@Entity
@Table(indexes={@Index(columnList="request_id"), @Index(columnList="date")})
public class PullRequestUpdate extends AbstractEntity {

	@Serial
	private static final long serialVersionUID = 1L;

	public static final String REFS_PREFIX = "refs/updates/";
	
	@ManyToOne(fetch=FetchType.LAZY)
	@JoinColumn(nullable=false)
	private PullRequest request;
	
	@Column(nullable=false)
	private String headCommitHash;

	@Column(nullable=false)
	private String targetHeadCommitHash;

	@Column(nullable=false)
	private Date date = new Date();

	private transient ObjectId comparisonTarget;

	private transient ComparisonBase comparisonBase;

	public String getTargetHeadCommitHash() {
		return targetHeadCommitHash;
	}

	public void recordTarget(ObjectId tip) {
		comparisonTarget = null;
		targetHeadCommitHash = tip.name();
	}

	public String getTargetHeadRef() {
		return REFS_PREFIX + Objects.requireNonNull(getId()) + "/target";
	}

	public PullRequest getRequest() {
		return request;
	}

	public void setRequest(PullRequest request) {
		this.request = request;
	}

	public String getHeadCommitHash() {
		return headCommitHash;
	}
	
	public void setHeadCommitHash(String headCommitHash) {
		comparisonTarget = null;
		this.headCommitHash = headCommitHash;
	}

	public Date getDate() {
		return date;
	}

	public void setDate(Date date) {
		this.date = date;
	}

	public String getHeadRef() {
		return REFS_PREFIX + Objects.requireNonNull(getId()) + "/head";
	}

	public List<RevCommit> getCommits() {
		return getRequest().getCommits(this);
	}
	
	public ObjectId getHeadCommitId() {
		return ObjectId.fromString(getHeadCommitHash());
	}

	public ObjectId getTargetHeadCommitId() {
		return ObjectId.fromString(getTargetHeadCommitHash());
	}
	
	public RevCommit getHeadCommit() {
		return request.getTargetProject().getRevCommit(ObjectId.fromString(getHeadCommitHash()), true);
	}

	/**
	 * Find the effective comparison base between this update's head and the specified
	 * target commit, considering target tips recorded through this update.
	 * The base may be a synthetic commit combining multiple merge bases.
	 *
	 * @return the comparison base, or {@code null} if no common ancestor exists
	 *         with the specified target or any recorded tip
	 */
	public @Nullable ComparisonBase getComparisonBase(ObjectId target) {
		if (!target.equals(comparisonTarget)) {
			var project = request.getProject();
			comparisonBase = OneDev.getInstance(GitService.class).getComparisonBase(project,
					request.isNew() ? request.getSourceProject() : project, getHeadCommitId(), target, request.getTargetTips(this, target));
			comparisonTarget = target;
		}
		return comparisonBase;
	}

}
