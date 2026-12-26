package io.onedev.server.model;

import static io.onedev.server.model.IssueField.PROP_NAME;
import static io.onedev.server.model.IssueField.PROP_ORDINAL;
import static io.onedev.server.model.IssueField.PROP_TYPE;
import static io.onedev.server.model.IssueField.PROP_VALUE;

import java.io.Serial;

import org.jspecify.annotations.Nullable;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.onedev.server.buildspecmodel.inputspec.InputSpec;
import io.onedev.server.buildspecmodel.inputspec.SecretInput;
import io.onedev.server.buildspecmodel.inputspec.textinput.TextInput;

@Entity
@Table(
		indexes={
				@Index(columnList="issue_id"), @Index(columnList=PROP_NAME), @Index(columnList=PROP_VALUE),
				@Index(columnList=PROP_TYPE), @Index(columnList=PROP_ORDINAL)}, 
		uniqueConstraints={@UniqueConstraint(columnNames={"issue_id", PROP_NAME, PROP_VALUE})})
public class IssueField extends AbstractEntity {

	@Serial
	private static final long serialVersionUID = 1L;

	public static final String PROP_ISSUE = "issue";
	
	public static final String PROP_NAME = "name";
	
	public static final String PROP_VALUE = "value";
	
	public static final String PROP_ORDINAL = "ordinal";
	
	public static final String PROP_TYPE = "type";
	
	@ManyToOne(fetch=FetchType.LAZY)
	@JoinColumn(nullable=false)
	private Issue issue;
	
	@Column(nullable=false)
	private String name;

	@Column(length=TextInput.MAX_LEN)
	@JsonIgnore
	private String value;

	@Column(nullable=false)
	private String type;

	private long ordinal;
	
	public Issue getIssue() {
		return issue;
	}

	public void setIssue(Issue issue) {
		this.issue = issue;
	}

	public String getName() {
		return name;
	}

	public void setName(String name) {
		this.name = name;
	}

	@Nullable
	public String getValue() {
		return value;
	}

	@JsonProperty(PROP_VALUE)
	@Nullable
	public String getMaskedValue() {
		return InputSpec.SECRET.equals(getType()) && getValue() != null ? SecretInput.MASK : getValue();
	}

	public void setValue(String value) {
		this.value = value;
	}

	public String getType() {
		return type;
	}

	public void setType(String type) {
		this.type = type;
	}

	public long getOrdinal() {
		return ordinal;
	}

	public void setOrdinal(long ordinal) {
		this.ordinal = ordinal;
	}

}
