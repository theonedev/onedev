package io.onedev.server.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Date;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.hibernate.Session;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.id.IdentifierGenerator;
import org.hibernate.mapping.SimpleValue;
import org.junit.jupiter.api.Test;

import io.onedev.commons.utils.ClassUtils;
import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.model.AbstractEntity;
import io.onedev.server.model.Build;
import io.onedev.server.model.Project;
import io.onedev.server.model.ProjectLastActivityDate;
import io.onedev.server.model.User;
import io.onedev.server.persistence.PrefixedNamingStrategy;
import io.onedev.server.persistence.SessionService;
import io.onedev.server.persistence.dao.DefaultDao;

class DefaultBuildServiceTest {

	@Test
	void findLatestMatchesRefPathsOnCaseInsensitiveDatabase() {
		var registry = new StandardServiceRegistryBuilder()
				.applySetting("hibernate.connection.url", "jdbc:hsqldb:mem:" + UUID.randomUUID() + ";sql.ignore_case=true")
				.applySetting("hibernate.connection.username", "sa")
				.applySetting("hibernate.cache.use_second_level_cache", false)
				.applySetting("hibernate.hbm2ddl.auto", "create-drop")
				.applySetting("jakarta.persistence.validation.mode", "none").build();
		try {
			var sources = new MetadataSources(registry);
			ClassUtils.findImplementations(AbstractEntity.class, AbstractEntity.class).forEach(sources::addAnnotatedClass);
			var metadata = sources.getMetadataBuilder().applyPhysicalNamingStrategy(new PrefixedNamingStrategy("o_")).build();
			var ids = new AtomicLong();
			for (var entity : metadata.getEntityBindings()) {
				((SimpleValue) entity.getIdentifier()).setCustomIdGeneratorCreator(context ->
						(IdentifierGenerator) (session, object) -> ids.incrementAndGet());
			}
			try (var factory = metadata.buildSessionFactory()) {
				factory.inTransaction(this::checkLatestBuilds);
			}
		} finally {
			StandardServiceRegistryBuilder.destroy(registry);
		}
	}

	private void checkLatestBuilds(Session session) {
		var sessions = mock(SessionService.class);
		when(sessions.getSession()).thenReturn(session);
		var builds = new DefaultBuildService();
		builds.dao = new DefaultDao(sessions, mock(ListenerRegistry.class));
		var user = new User();
		user.setName("builder");
		session.persist(user);
		var activity = new ProjectLastActivityDate();
		session.persist(activity);
		var project = new Project();
		project.setName("test");
		project.setPath("test");
		project.setLastActivityDate(activity);
		session.persist(project);

		build(session, project, user, 1, "refs/heads/main");
		build(session, project, user, 2, "refs/heads/main");
		build(session, project, user, 3, "refs/heads/release_1");
		build(session, project, user, 4, "refs/heads/release-1");
		build(session, project, user, 5, "refs/tags/v%1");
		build(session, project, user, 6, "refs/tags/v21");
		build(session, project, user, 7, "refs/tags/V22");
		build(session, project, user, 8, "refs/heads/support/5");
		build(session, project, user, 9, "refs/heads/support/5/x");
		// The newest matching build can be beyond the first batch of candidates.
		for (int i = 10; i <= 120; i++)
			build(session, project, user, i, "refs/heads/Main");

		assertEquals(2, builds.findLatest(project, "CI", "refs/heads/main").getNumber());
		assertNull(builds.findLatest(project, "CI", "refs/heads/MAIN"));
		assertEquals(3, builds.findLatest(project, "CI", "refs/heads/release_1").getNumber());
		assertEquals(3, builds.findLatest(project, "CI", "refs/heads/release_?").getNumber());
		assertEquals(5, builds.findLatest(project, "CI", "refs/tags/v%1").getNumber());
		assertEquals(5, builds.findLatest(project, "CI", "refs/tags/v%*").getNumber());
		assertEquals(6, builds.findLatest(project, "CI", "refs/tags/v*").getNumber());
		assertEquals(8, builds.findLatest(project, "CI", "refs/heads/support/*").getNumber());
		assertEquals(9, builds.findLatest(project, "CI", "refs/heads/support/**").getNumber());
		assertEquals(9, builds.findLatest(project, "CI", "refs/heads/support/").getNumber());
		assertEquals(2, builds.findLatest(project, "CI", "refs/heads/main/**").getNumber());
		assertEquals(8, builds.findLatest(project, "CI", "refs/heads/**/support/?").getNumber());
		assertEquals(9, builds.findLatest(project, "CI", "refs/heads/**/x").getNumber());
		assertEquals(2, builds.findLatest(project, "CI", "**/refs/heads/main").getNumber());
		assertEquals(2, builds.findLatest(project, "CI", "**/main").getNumber());
		assertEquals(120, builds.findLatest(project, "CI", null).getNumber());
	}

	private void build(Session session, Project project, User user, long number, String refName) {
		var build = new Build();
		build.setProject(project);
		build.setNumberScope(project);
		build.setSubmitter(user);
		build.setNumber(number);
		build.setJobName("CI");
		build.setToken("test");
		build.setRefName(refName);
		build.setCommitHash("0".repeat(40));
		build.setStatus(Build.Status.SUCCESSFUL);
		build.setSubmitDate(new Date());
		build.setSubmitReason("test");
		session.persist(build);
	}
}
