package io.onedev.server.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Date;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.id.IdentifierGenerator;
import org.hibernate.mapping.SimpleValue;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.onedev.commons.utils.ClassUtils;
import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.model.AbstractEntity;
import io.onedev.server.model.EmailAddress;
import io.onedev.server.model.User;
import io.onedev.server.persistence.PrefixedNamingStrategy;
import io.onedev.server.persistence.SessionService;
import io.onedev.server.persistence.dao.DefaultDao;

class PasswordResetTest {
	private static StandardServiceRegistry registry;
	private static SessionFactory factory;
	private Long userId;
	private Long primaryId;
	private Long secondaryId;

	@BeforeAll
	static void createDatabase() {
		registry = new StandardServiceRegistryBuilder()
				.applySetting("hibernate.connection.url", "jdbc:hsqldb:mem:reset_" + UUID.randomUUID() + ";hsqldb.tx=mvcc;sql.ignore_case=true")
				.applySetting("hibernate.connection.username", "sa")
				.applySetting("hibernate.cache.use_second_level_cache", false)
				.applySetting("hibernate.hbm2ddl.auto", "create-drop")
				.applySetting("jakarta.persistence.validation.mode", "none").build();
		var sources = new MetadataSources(registry);
		ClassUtils.findImplementations(AbstractEntity.class, AbstractEntity.class).forEach(sources::addAnnotatedClass);
		var metadata = sources.getMetadataBuilder().applyPhysicalNamingStrategy(new PrefixedNamingStrategy("o_")).build();
		var ids = new AtomicLong();
		for (var entity : metadata.getEntityBindings()) {
			((SimpleValue) entity.getIdentifier()).setCustomIdGeneratorCreator(context ->
					(IdentifierGenerator) (session, object) -> ids.incrementAndGet());
		}
		factory = metadata.buildSessionFactory();
	}

	@AfterAll
	static void closeDatabase() {
		if (factory != null)
			factory.close();
		StandardServiceRegistryBuilder.destroy(registry);
	}

	private DefaultUserService users(Session session) {
		var sessions = mock(SessionService.class);
		when(sessions.getSession()).thenReturn(session);
		var users = new DefaultUserService();
		users.dao = new DefaultDao(sessions, mock(ListenerRegistry.class));
		return users;
	}

	@BeforeEach
	void setup() {
		factory.inTransaction(s -> {
			var user = new User();
			user.setName(UUID.randomUUID().toString());
			user.setPassword("initial");
			s.persist(user);
			userId = user.getId();
			primaryId = address(s, user, "primary", true, true);
			secondaryId = address(s, user, "secondary", false, true);
			address(s, user, "unverified", false, false);
		});
	}

	private Long address(Session s, User user, String value, boolean primary, boolean verified) {
		var address = new EmailAddress();
		address.setValue(value + userId + "@example.com");
		address.setOwner(user);
		address.setPrimary(primary);
		if (verified)
			address.setVerificationCode(null);
		s.persist(address);
		return address.getId();
	}

	private String issue() {
		return factory.fromTransaction(session -> {
			var user = session.find(User.class, userId);
			return users(session).issuePasswordReset(user, user.getName()).code();
		});
	}

	private void assertRejected(String code) {
		factory.inTransaction(session -> {
			var users = users(session);
			assertNull(users.findByPasswordResetCode(code));
			assertFalse(users.resetPassword(code, "invalid"));
		});
	}

	@Test
	void changingOrRemovingPasswordRevokesOutstandingLinks() {
		var code = issue();
		factory.inTransaction(session -> users(session).findByPasswordResetCode(code).setPassword("changed"));
		assertRejected(code);

		var next = issue();
		factory.inTransaction(session -> session.find(User.class, userId).setPassword(null));
		assertRejected(next);
		var setupCode = factory.fromTransaction(session -> {
			var user = session.find(User.class, userId);
			assertNull(users(session).issuePasswordReset(user, user.getName()));
			return users(session).issuePasswordReset(user, null).code();
		});
		factory.inTransaction(session -> session.find(User.class, userId).setPassword("admin-set"));
		assertRejected(setupCode);
	}

	private DefaultEmailAddressService emails(Session session) {
		var emails = new DefaultEmailAddressService();
		var users = users(session);
		emails.dao = users.dao;
		try {
			FieldUtils.writeField(emails, "userService", users, true);
		} catch (IllegalAccessException e) {
			throw new RuntimeException(e);
		}
		return emails;
	}

	@Test
	void changingPrimaryOrDeletingSecondaryRevokesOutstandingLinks() {
		var code = issue();
		factory.inTransaction(session -> emails(session).setAsPrimary(session.find(EmailAddress.class, secondaryId)));
		assertRejected(code);

		var secondary = factory.fromTransaction(session -> {
			var user = session.find(User.class, userId);
			var users = users(session);
			assertEquals("secondary" + userId + "@example.com", users.issuePasswordReset(user, user.getName()).emailAddress());
			return users.issuePasswordReset(user, "primary" + userId + "@EXAMPLE.COM").code();
		});
		factory.inTransaction(session -> emails(session).delete(session.find(EmailAddress.class, primaryId)));
		assertRejected(secondary);
		factory.inTransaction(session -> {
			var user = session.find(User.class, userId);
			assertNull(users(session).issuePasswordReset(user, "primary" + userId + "@example.com"));
			assertNull(users(session).issuePasswordReset(user, "unverified" + userId + "@example.com"));
		});
	}

	@Test
	void rejectsCodesWithoutAnExpiry() {
		var code = issue();
		factory.inTransaction(session -> session.createMutationQuery(
				"update User set passwordResetCodeExpireDate = null where id = :id")
				.setParameter("id", userId).executeUpdate());
		assertRejected(code);
	}

	@Test
	void rejectsReplacedExpiredAndUsedCodes() {
		var old = issue();
		var code = issue();
		assertRejected(old);
		factory.inTransaction(session -> {
			assertNotNull(users(session).findByPasswordResetCode(code));
			session.createMutationQuery("update User set passwordResetCodeExpireDate = :expired where id = :id")
					.setParameter("expired", new Date(0)).setParameter("id", userId).executeUpdate();
		});
		assertRejected(code);
		var valid = issue();
		factory.inTransaction(session -> assertTrue(users(session).resetPassword(valid, "changed")));
		assertRejected(valid);
		factory.inTransaction(session -> assertEquals("changed", session.find(User.class, userId).getPassword()));
	}

	@Test
	void onlyOneConcurrentSubmissionCanConsumeTheCode() throws Exception {
		var code = issue();
		var pool = Executors.newFixedThreadPool(2);
		var barrier = new CyclicBarrier(2);
		try {
			Callable<Boolean> submit = () -> {
				try (var session = factory.openSession()) {
					var tx = session.beginTransaction();
					var users = users(session);
					assertNotNull(users.findByPasswordResetCode(code));
					barrier.await(10, TimeUnit.SECONDS);
					var result = users.resetPassword(code, "changed");
					tx.commit();
					return result;
				}
			};
			var first = pool.submit(submit);
			var second = pool.submit(submit);
			assertNotEquals(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
		} finally {
			pool.shutdownNow();
		}
	}
}
