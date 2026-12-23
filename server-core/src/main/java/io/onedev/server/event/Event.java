package io.onedev.server.event;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.onedev.server.web.util.WicketUtils;
import io.onedev.server.web.websocket.PageKey;

import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.io.Serializable;

public abstract class Event implements Serializable {

	@Serial
	private static final long serialVersionUID = 1L;
	
	// Keep the originating page when project events are dispatched to the active server.
	@JsonIgnore
	private final PageKey sourcePage;
	
	public Event() {
		sourcePage = WicketUtils.getPageKey(); 
	}
	
	@Nullable
	public PageKey getSourcePage() {
		return sourcePage;
	}
	
}
