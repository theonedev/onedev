package io.onedev.server.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.junit.jupiter.api.Test;

import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.User;

class DefaultCodeCommentServiceTest {

	@Test
	void recordsOnlyTheUserWhoLastChangedStatus() throws IllegalAccessException {
		var service = new DefaultCodeCommentService();
		var listeners = mock(ListenerRegistry.class);
		FieldUtils.writeField(service, "listenerRegistry", listeners, true);

		var comment = new CodeComment();
		var first = new User();
		var second = new User();

		assertNull(comment.getStatusChangedBy());
		service.changeStatus(comment, first, true);
		assertTrue(comment.isResolved());
		assertSame(first, comment.getStatusChangedBy());

		service.changeStatus(List.of(comment), second, true);
		assertSame(first, comment.getStatusChangedBy());

		service.changeStatus(comment, second, false);
		assertFalse(comment.isResolved());
		assertSame(second, comment.getStatusChangedBy());
		assertEquals(0, comment.getReplyCount());
		verifyNoInteractions(listeners);
	}
}
