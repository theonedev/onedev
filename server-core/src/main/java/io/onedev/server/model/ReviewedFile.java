package io.onedev.server.model;

import jakarta.persistence.*;
import java.io.Serial;
import java.util.Date;

import static io.onedev.server.model.ReviewedFile.*;

@Entity
@Table(
		indexes={
				@Index(columnList= PROP_COMMIT_HASH),
				@Index(columnList= PROP_BLOB_PATH), @Index(columnList = PROP_DATE)
		}, uniqueConstraints = {
				@UniqueConstraint(columnNames={"user_id", PROP_COMMIT_HASH, PROP_BLOB_PATH})
		}
)
public class ReviewedFile extends AbstractEntity {

	@Serial
	private static final long serialVersionUID = 1L;
	
	public static final String PROP_USER = "user";
	
	public static final String PROP_COMMIT_HASH = "commitHash";
	
	public static final String PROP_BLOB_PATH = "blobPath";
	
	public static final String PROP_DATE = "date";

	@ManyToOne(fetch=FetchType.LAZY)
	@JoinColumn(nullable=false)
	private User user;
	
	@Column(nullable=false)
	private String commitHash;
	
	@Column(nullable=false)
	private String blobPath;
	
	@Column(nullable = false)
	private Date date;

	public User getUser() {
		return user;
	}

	public void setUser(User user) {
		this.user = user;
	}

	public String getCommitHash() {
		return commitHash;
	}

	public void setCommitHash(String commitHash) {
		this.commitHash = commitHash;
	}

	public String getBlobPath() {
		return blobPath;
	}

	public void setBlobPath(String blobPath) {
		this.blobPath = blobPath;
	}

	public Date getDate() {
		return date;
	}

	public void setDate(Date date) {
		this.date = date;
	}

}
