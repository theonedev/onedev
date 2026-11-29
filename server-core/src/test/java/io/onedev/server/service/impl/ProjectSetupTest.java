package io.onedev.server.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Set;

import org.apache.shiro.authz.Permission;
import org.apache.shiro.subject.Subject;
import org.junit.jupiter.api.Test;

import io.onedev.server.model.Project;

class ProjectSetupTest {

	private Project project(Long id, String name) {
		var project = new Project();
		project.setId(id);
		project.setName(name);
		project.setPath(name);
		return project;
	}

	@Test
	void setupAllowsChildrenOfExistingProjects() {
		var service = spy(new DefaultProjectService(Set.of()));
		var parent = project(1L, "parent");
		doReturn(parent).doReturn(null).when(service).find(any());
		var subject = mock(Subject.class);
		when(subject.isPermitted(any(Permission.class))).thenReturn(true);
		var child = service.setup(subject, "parent/child");
		assertTrue(child.isNew());
		assertSame(parent, child.getParent());
		assertEquals("parent/child", child.getPath());
	}

}
