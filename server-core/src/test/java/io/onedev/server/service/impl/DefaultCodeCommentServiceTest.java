package io.onedev.server.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Set;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.junit.jupiter.api.Test;

import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.event.project.codecomment.CodeCommentStatusChanged;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;

class DefaultCodeCommentServiceTest {

	@Test
	void recordsOnlyTheUserWhoLastChangedStatus() throws IllegalAccessException {
		var service = new DefaultCodeCommentService();
		var listeners = mock(ListenerRegistry.class);
		FieldUtils.writeField(service, "listenerRegistry", listeners, true);

		var project = new Project();
		project.setId(1L);
		var comment = new CodeComment();
		comment.setId(2L);
		comment.setProject(project);
		var first = new User();
		var second = new User();

		assertNull(comment.getStatusChangedBy());
		service.changeStatus(comment, first, true);
		assertTrue(comment.isResolved());
		assertSame(first, comment.getStatusChangedBy());
		verify(listeners).post(argThat(event -> event instanceof CodeCommentStatusChanged changed
				&& changed.getCommentIds().equals(Set.of(comment.getId()))));

		service.changeStatus(List.of(comment), second, true);
		assertSame(first, comment.getStatusChangedBy());
		verifyNoMoreInteractions(listeners);

		service.changeStatus(comment, second, false);
		assertFalse(comment.isResolved());
		assertSame(second, comment.getStatusChangedBy());
		verify(listeners, times(2)).post(isA(CodeCommentStatusChanged.class));
		verifyNoMoreInteractions(listeners);
	}
}
