package io.onedev.server.workspace;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Date;
import java.util.List;

import jakarta.persistence.LockModeType;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.hibernate.Session;
import org.hibernate.query.Query;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import io.onedev.commons.utils.PlanarRange;
import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.event.project.workspace.WorkspaceCreated;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.Project;
import io.onedev.server.model.User;
import io.onedev.server.model.Workspace;
import io.onedev.server.model.support.Mark;
import io.onedev.server.model.support.workspace.spec.TaskAutomation;
import io.onedev.server.model.support.workspace.spec.WorkspaceSpec;
import io.onedev.server.persistence.SequenceGenerator;
import io.onedev.server.persistence.dao.Dao;

class CodeCommentWorkspaceTest {

	@Test
	@SuppressWarnings("unchecked")
	void reusesPendingWorkspaceWithTheFirstEventTimestamp() throws Exception {
		var service = new DefaultWorkspaceService();
		var dao = mock(Dao.class);
		var session = mock(Session.class);
		var listeners = mock(ListenerRegistry.class);
		FieldUtils.writeField(service, "dao", dao, true);
		FieldUtils.writeField(service, "listenerRegistry", listeners, true);
		FieldUtils.writeField(service, "numberGenerator", mock(SequenceGenerator.class), true);
		when(dao.getSession()).thenReturn(session);
		Query<Workspace> query = mock(Query.class, RETURNS_SELF);
		when(session.createQuery(anyString(), eq(Workspace.class))).thenReturn(query);

		var project = mock(Project.class);
		var spec = new WorkspaceSpec();
		spec.setName("automation");
		spec.setTaskAutomation(new TaskAutomation());
		when(project.getHierarchyWorkspaceSpecs()).thenReturn(List.of(spec));
		when(project.getForkRoot()).thenReturn(project);
		var ai = new User();
		ai.setId(1L);
		ai.setType(User.Type.AI);
		var comment = new CodeComment();
		comment.setId(7L);
		comment.setProject(project);
		comment.setMark(Mark.of("a".repeat(40), "file", new PlanarRange(0, 0, 1, 2)));
		var date = new Date();
		service.workOnCodeComment(ai, comment, date, List.of(2L, 1L, 2L));

		var captured = ArgumentCaptor.forClass(Workspace.class);
		verify(dao).persist(captured.capture());
		var workspace = captured.getValue();
		assertSame(comment, workspace.getTaskTarget());
		assertSame(ai, workspace.getUser());
		assertEquals("automation", workspace.getSpecName());
		assertEquals(comment.getMark().getCommitHash(), workspace.getCommitHash());
		assertNull(workspace.getBranch());
		assertTrue(workspace.getTaskUserPrompt().contains("work-on-code-comment"));
		assertTrue(workspace.getTaskUserPrompt().contains("submit-code-comment-work"));
		assertTrue(workspace.getTaskUserPrompt().contains("code comment 7"));
		var prompt = workspace.getTaskUserPrompt();
		assertTrue(prompt.contains("around and since " + date.toInstant()));

		workspace.setId(10L);
		when(query.list()).thenReturn(List.of(workspace));
		service.workOnCodeComment(ai, comment, new Date(date.getTime() + 1000), List.of(1L, 3L));
		verify(query, times(2)).setParameter("codeComment", comment);
		verify(session, times(2)).lock(comment, LockModeType.PESSIMISTIC_WRITE);
		verify(listeners).post(any(WorkspaceCreated.class));
		verify(dao, times(2)).persist(workspace);
		assertEquals(prompt, workspace.getTaskUserPrompt());
		assertEquals(List.of(1L, 2L, 2L, 3L), workspace.getParticipatingUserIds().stream().sorted().toList());
	}
}
