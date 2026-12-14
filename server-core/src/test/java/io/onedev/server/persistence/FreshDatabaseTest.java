package io.onedev.server.persistence;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.HashMap;
import java.util.UUID;

import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.onedev.commons.utils.ClassUtils;
import io.onedev.server.data.DefaultDataService;
import io.onedev.server.model.AbstractEntity;
import io.onedev.server.model.EntityIdCounter;
import io.onedev.server.model.ModelVersion;

public class FreshDatabaseTest {

    @TempDir
    Path directory;

    @Test
    public void seedsEntityIdCountersOnFirstStartup() throws Exception {
        var url = "jdbc:hsqldb:mem:" + UUID.randomUUID();
        var registry = new StandardServiceRegistryBuilder()
                .applySetting("hibernate.connection.url", url)
                .applySetting("hibernate.connection.username", "sa")
                .applySetting("hibernate.cache.use_second_level_cache", false).build();
        try (var connection = DriverManager.getConnection(url, "sa", "")) {
            var naming = new PrefixedNamingStrategy("o_");
            var sources = new MetadataSources(registry);
            ClassUtils.findImplementations(AbstractEntity.class, AbstractEntity.class).stream()
                    .filter(type -> type.isAnnotationPresent(jakarta.persistence.Entity.class))
                    .forEach(sources::addAnnotatedClass);
            var metadata = sources.getMetadataBuilder().applyPhysicalNamingStrategy(naming).build();
            var factories = new DefaultSessionFactoryService();
            inject(factories, "metadata", metadata);
            Files.createDirectories(directory.resolve("conf"));
            Files.writeString(directory.resolve("conf/hibernate.properties"),
                    "hibernate.dialect=org.hibernate.dialect.HSQLDialect\nhibernate.connection.url=" + url + "\n");
            var data = new DefaultDataService();
            inject(data, "sessionFactoryService", factories);
            inject(data, "physicalNamingStrategy", naming);
            inject(data, "hibernateConfig", new HibernateConfig(directory.toFile()));
            PersistenceUtils.callWithTransaction(connection, () -> {
                data.populateDatabase(connection);
                return null;
            });
            // A subsequent startup must preserve existing rows instead of seeding again.
            PersistenceUtils.callWithTransaction(connection, () -> {
                data.populateDatabase(connection);
                return null;
            });
            var maxIds = new HashMap<String, Long>();
            try (var statement = connection.createStatement(); var rows = statement.executeQuery(
                    "select o_entityName, o_maxId from o_EntityIdCounter")) {
                while (rows.next())
                    assertNull(maxIds.put(rows.getString(1), rows.getLong(2)));
            }
            assertEquals(metadata.getEntityBindings().size(), maxIds.size());
            for (var binding : metadata.getEntityBindings()) {
                var type = binding.getMappedClass();
                long expected = type == EntityIdCounter.class ? maxIds.size() : type == ModelVersion.class ? 1 : 0;
                assertEquals(expected, maxIds.get(type.getName()), type.getName());
            }
        } finally {
            StandardServiceRegistryBuilder.destroy(registry);
        }
    }

    private static void inject(Object target, String name, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
