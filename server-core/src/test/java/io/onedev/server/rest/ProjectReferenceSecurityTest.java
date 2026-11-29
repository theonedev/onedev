package io.onedev.server.rest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import jakarta.persistence.EntityNotFoundException;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.json.JsonMapper;

import io.onedev.commons.loader.AppLoader;
import io.onedev.server.model.*;
import io.onedev.server.persistence.dao.Dao;
import io.onedev.server.util.jackson.hibernate.HibernateObjectMapperModule;

class ProjectReferenceSecurityTest {

	@Test
	void jsonProjectReferencesUseDaoLookups() throws Exception {
		var dao = mock(Dao.class);
		var ordinary = new Project();
		ordinary.setId(1L);
		when(dao.load(Project.class, 1L)).thenReturn(ordinary);
		when(dao.load(Project.class, -1L)).thenThrow(new EntityNotFoundException());
		var mapper = JsonMapper.builder()
				.visibility(PropertyAccessor.ALL, Visibility.NONE)
				.visibility(PropertyAccessor.FIELD, Visibility.ANY)
				.addModule(new HibernateObjectMapperModule(dao)).build();
		try (var loader = mockStatic(AppLoader.class)) {
			loader.when(() -> AppLoader.getInstance(Dao.class)).thenReturn(dao);
			for (var type : new Class<?>[] {UserAuthorization.class, GroupAuthorization.class,
					BaseAuthorization.class, AccessTokenAuthorization.class, Iteration.class, ProjectLabel.class}) {
				assertThrows(JsonMappingException.class, () -> mapper.readValue("{\"projectId\":-1}", type));
			}
			assertThrows(JsonMappingException.class,
					() -> mapper.readValue("{\"targetProjectId\":-1}", PullRequest.class));
			verify(dao, times(7)).load(Project.class, -1L);
			assertSame(ordinary, mapper.readValue("{\"projectId\":1}", Iteration.class).getProject());
		}
	}
}
