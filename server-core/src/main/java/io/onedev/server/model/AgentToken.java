package io.onedev.server.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.apache.commons.codec.digest.DigestUtils;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.io.Serial;
import java.util.UUID;

import static io.onedev.server.model.AgentToken.PROP_VALUE_HASH;

@Entity
@Table(indexes={@Index(columnList=PROP_VALUE_HASH, unique=true)})
@Cache(usage=CacheConcurrencyStrategy.READ_WRITE)
public class AgentToken extends AbstractEntity {
	
	@Serial
	private static final long serialVersionUID = 1L;

	public static final String PROP_VALUE_HASH = "valueHash";

	@Column(nullable=false)
	@JsonIgnore
	private String valueHash;

	public String generate() {
		var value = UUID.randomUUID().toString();
		setValue(value);
		return value;
	}

	public void setValue(String value) {
		valueHash = DigestUtils.sha256Hex(value);
	}

}
