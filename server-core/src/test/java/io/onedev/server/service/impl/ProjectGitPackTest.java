package io.onedev.server.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.Path;
import java.util.Set;

import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.onedev.server.model.support.code.GitPackConfig;

public class ProjectGitPackTest {

	@TempDir
	Path directory;

	@Test
	void effectiveValuesAreWrittenAndClearedInRepositoryConfig() throws Exception {
		var service = spy(new DefaultProjectService(Set.of()));
		try (var repository = FileRepositoryBuilder.create(directory.resolve("repo.git").toFile())) {
			repository.create(true);
			doReturn(repository).when(service).getRepository(1L);
			var config = new GitPackConfig();
			config.setThreads("3");
			config.setWindowMemory("128m");
			config.setPackSizeLimit("1g");
			config.setWindow("20");
			service.checkGitConfig(1L, config);
			var stored = repository.getConfig();
			stored.load();
			assertEquals("3", stored.getString("pack", null, "threads"));
			assertEquals("128m", stored.getString("pack", null, "windowMemory"));
			assertEquals("1g", stored.getString("pack", null, "packSizeLimit"));
			assertEquals("20", stored.getString("pack", null, "window"));
			service.checkGitConfig(1L, new GitPackConfig());
			stored.load();
			assertNull(stored.getString("pack", null, "threads"));
			assertNull(stored.getString("pack", null, "windowMemory"));
			assertNull(stored.getString("pack", null, "packSizeLimit"));
			assertNull(stored.getString("pack", null, "window"));
		}
	}
}
