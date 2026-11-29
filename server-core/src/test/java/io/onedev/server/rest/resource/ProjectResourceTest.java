package io.onedev.server.rest.resource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.lang.reflect.InvocationTargetException;
import java.util.List;

import jakarta.persistence.EntityNotFoundException;
import jakarta.ws.rs.PathParam;

import org.junit.jupiter.api.Test;

import io.onedev.server.model.Project;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.ProjectService;

class ProjectResourceTest {

	private void inject(Object target, String name, Object value) throws Exception {
		var field = target.getClass().getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	@Test
	void projectAndRepositoryIdEndpointsUseProjectServiceLookups() throws Exception {
		var projects = mock(ProjectService.class);
		when(projects.load(-1L)).thenThrow(new EntityNotFoundException());
		int checked = 0;
		for (var resource: List.of(new ProjectResource(), new RepositoryResource())) {
			inject(resource, "projectService", projects);
			for (var method: resource.getClass().getDeclaredMethods()) {
				var parameters = method.getParameters();
				if (parameters.length != 0 && parameters[0].isAnnotationPresent(PathParam.class)
						&& parameters[0].getAnnotation(PathParam.class).value().equals("projectId")) {
					var args = new Object[parameters.length];
					args[0] = -1L;
					for (int i = 1; i < args.length; i++) {
						if (parameters[i].getType() == int.class)
							args[i] = 0;
						else if (parameters[i].getType() == boolean.class)
							args[i] = false;
					}
					var exception = assertThrows(InvocationTargetException.class, () -> method.invoke(resource, args), method.getName());
					assertInstanceOf(EntityNotFoundException.class, exception.getCause(), method.getName());
					checked++;
				}
			}
		}
		assertTrue(checked >= 25);
		verify(projects, times(checked)).load(-1L);
	}

	@Test
	void parentAndForkReferencesUseProjectServiceLookups() {
		var projects = mock(ProjectService.class);
		when(projects.load(-1L)).thenThrow(new EntityNotFoundException());
		var project = new Project();
		for (boolean parent: List.of(true, false)) {
			var data = new ProjectResource.ProjectData();
			if (parent)
				data.setParentId(-1L);
			else
				data.setForkedFromId(-1L);
			assertThrows(EntityNotFoundException.class, () -> data.populate(project, projects));
		}
		verify(projects, times(2)).load(-1L);
	}

	@Test
	void normalProjectSettingsRemainAccessibleToTheirManager() throws Exception {
		var projects = mock(ProjectService.class);
		var project = new Project(); project.setId(1L);
		when(projects.load(1L)).thenReturn(project);
		var resource = new ProjectResource(); inject(resource, "projectService", projects);
		try (var security = mockStatic(SecurityUtils.class)) {
			security.when(() -> SecurityUtils.canManageProject(project)).thenReturn(true);
			assertSame(project.getBuildSetting(), resource.getSetting(1L).getBuildSetting());
		}
	}
}
