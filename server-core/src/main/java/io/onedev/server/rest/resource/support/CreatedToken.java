package io.onedev.server.rest.resource.support;

import java.io.Serial;
import java.io.Serializable;

import io.onedev.server.rest.annotation.Api;

public class CreatedToken implements Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

	@Api(order=100)
	private final Long id;

	@Api(order=200, description="The secret value, returned only at creation")
	private final String value;

	public CreatedToken(Long id, String value) {
		this.id = id;
		this.value = value;
	}

}
