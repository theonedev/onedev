package io.onedev.server.model.support;

import io.onedev.server.model.User;
import jakarta.persistence.*;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

@Embeddable
public class LastActivity implements Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

	private static final int MAX_DESCRIPTION_LEN = 255;

	public static final String COLUMN_USER = "LAST_ACTIVITY_USER";
	
	public static final String COLUMN_DATE = "LAST_ACTIVITY_DATE";
	
	public static final String COLUMN_DESCRIPTION = "LAST_ACTIVITY_DESCRIPTION";

	public static final String PROP_DATE = "date";
	
	@ManyToOne(fetch=FetchType.LAZY)
	@JoinColumn(name=COLUMN_USER)
	private User user;
	
	@Column(name=COLUMN_DATE, nullable=false)
	private Date date;
	
	@Column(name=COLUMN_DESCRIPTION, nullable=false, length=MAX_DESCRIPTION_LEN)
	private String description;

	public LastActivity() {
	}

	public LastActivity(@Nullable User user, Date date, ActivityDescription description) {
		this.user = user;
		this.date = date;
		setDescription(user != null ? description.action() : description.withoutActor());
	}

	@Nullable
	public User getUser() {
		return user;
	}

	public void setUser(User user) {
		this.user = user;
	}

	public Date getDate() {
		return date;
	}

	public void setDate(Date date) {
		this.date = date;
	}

	public String getDescription() {
		return description;
	}

	public void setDescription(String description) {
		this.description = StringUtils.abbreviate(description, MAX_DESCRIPTION_LEN);
	}

}
