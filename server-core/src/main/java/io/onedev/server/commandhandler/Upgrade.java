package io.onedev.server.commandhandler;

import static io.onedev.server.oem.OemUtils.interpolate;
import static io.onedev.server.persistence.PersistenceUtils.callWithLock;
import static io.onedev.server.persistence.PersistenceUtils.openConnection;
import static java.lang.Integer.parseInt;
import static java.lang.String.valueOf;
import static java.lang.System.lineSeparator;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.apache.commons.io.FileUtils.writeStringToFile;
import static org.hibernate.cfg.AvailableSettings.DIALECT;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_JDBC_URL;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.SQLException;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.inject.Singleton;

import org.apache.commons.lang3.Strings;
import org.apache.commons.lang3.SystemUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.eclipse.jgit.internal.storage.file.FileRepository;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.RefUpdate;
import org.eclipse.jgit.lib.Repository;
import org.joda.time.DateTime;
import org.joda.time.format.DateTimeFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.base.Joiner;
import com.google.common.base.Splitter;

import io.onedev.commons.bootstrap.Bootstrap;
import io.onedev.commons.loader.AbstractPlugin;
import io.onedev.commons.utils.ExplicitException;
import io.onedev.commons.utils.FileUtils;
import io.onedev.commons.utils.StringUtils;
import io.onedev.commons.utils.command.Commandline;
import io.onedev.commons.utils.command.LineConsumer;
import io.onedev.server.OneDev;
import io.onedev.server.data.migration.DataMigrator;
import io.onedev.server.data.migration.MigrationHelper;
import io.onedev.server.exception.ExceptionUtils;
import io.onedev.server.git.GitUtils;
import io.onedev.server.jetty.MaintenanceProbeServer;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.PullRequestUpdate;
import io.onedev.server.persistence.HibernateConfig;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.util.SemanticVersion;
import io.onedev.server.util.SiteSyncUtils;

@Singleton
public class Upgrade extends AbstractPlugin {

	public static final String COMMAND = "upgrade";
	
	private static final Logger logger = LoggerFactory.getLogger(Upgrade.class);
	
	public static final String BACKUP_DATETIME_FORMAT = "yyyy-MM-dd_HH-mm-ss";
	
	public static final String DB_BACKUP_DIR = "db-backup";
	
	private static final String INCOMPATIBILITIES_DIR = "incompatibilities";
	
	private static final String RELEASE_PROPS_FILE = "release.properties";
	
	public static final String INCOMPATIBILITIES_FILE = INCOMPATIBILITIES_DIR + "/incompatibilities.md";
	
	public static final String INCOMPATIBILITIES_SINCE_UPGRADED_VERSION_FILE = INCOMPATIBILITIES_DIR + "/since-upgraded-version.md"; 
	
	public static final String CHECKED_INCOMPATIBILITIES_SINCE_UPGRADED_VERSION_FILE = INCOMPATIBILITIES_DIR + "/checked-since-upgraded-version.md"; 
	
	private File upgradeDir;
	
	protected Commandline buildCommandline(File upgradeDir, String command, String...commandArgs) {
		String version = loadReleaseProps(new File(upgradeDir, RELEASE_PROPS_FILE)).getProperty("version");
		
		if (version == null) {
			File versionFile = new File(upgradeDir, "version.txt");
			if (versionFile.exists()) {
				try {
					version = FileUtils.readFileToString(versionFile, Charset.defaultCharset()).trim();
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
			}
		}
		
		if (version == null)
			version = "1.0-EAP-build26";
		
		String bootstrapClass;
		if (version.startsWith("1.0-EAP")) {
			int build = parseInt(StringUtils.substringAfterLast(version, "build"));
			if (build <= 26)
				bootstrapClass = "com.gitplex.commons.bootstrap.Bootstrap";
			else
				bootstrapClass = "com.gitplex.launcher.bootstrap.Bootstrap";
		} else if (version.startsWith("1.0.0")) {
			bootstrapClass = "com.gitplex.launcher.bootstrap.Bootstrap";
		} else if (version.startsWith("1.0.1")) {
			bootstrapClass = "com.turbodev.launcher.bootstrap.Bootstrap";
		} else if (version.startsWith("2.0.")) {
			bootstrapClass = "io.onedev.launcher.bootstrap.Bootstrap";
		} else if (version.startsWith("3.") || version.startsWith("4.0.") || version.startsWith("4.1.")
				|| version.startsWith("4.2.") || version.startsWith("4.3.") || version.startsWith("4.4.")
				|| version.startsWith("4.5.") || version.startsWith("4.6.") || version.startsWith("4.7.")
				|| version.startsWith("4.8.") || version.startsWith("4.9.")) {
			bootstrapClass = "io.onedev.commons.launcher.bootstrap.Bootstrap";
		} else {
			bootstrapClass = "io.onedev.commons.bootstrap.Bootstrap";
		}
		
		if (version.startsWith("1.") ||  version.startsWith("2.")) {
			switch (command) {
			case "check-data-version":
				command = "check_data_version";
				break;
			case "backup-db":
				command = "backup";
				break;
			case "clean-db":
				command = "clean";
				break;
			}
		}
		Commandline cmdline= new Commandline(System.getProperty("java.home") + "/bin/java");
		// Older servers discard the fully qualified MySQL dialect and infer MariaDB
		// from the driver name when they inherit the new environment settings.
		// Use Hibernate's short name to keep MySQL explicit during the upgrade.
		if ("org.hibernate.dialect.MySQLDialect".equals(getDialect(upgradeDir))
				&& (HibernateConfig.MARIADB_DRIVER.equals(System.getenv("hibernate_connection_driver_class"))
						|| HibernateConfig.MARIADB_DRIVER.equals(System.getenv("jakarta_persistence_jdbc_driver"))))
			cmdline.envs().put("hibernate_dialect", "MySQL");
		cmdline.addArgs(
				"-Xmx" + Runtime.getRuntime().maxMemory()/1024/1024 + "m",
				"--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
				"--add-opens=java.base/java.lang=ALL-UNNAMED",
				"--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
				"--add-opens=java.base/java.lang.invoke=ALL-UNNAMED",
				"--add-opens=java.base/java.util=ALL-UNNAMED",
				"--add-opens=java.base/java.text=ALL-UNNAMED",
				"--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
				"--add-modules=java.se",				
				"--add-exports=java.base/jdk.internal.ref=ALL-UNNAMED",
				"--add-opens=java.management/sun.management=ALL-UNNAMED",
				"--add-opens=jdk.management/com.sun.management.internal=ALL-UNNAMED",
				"--add-opens=java.base/sun.nio.fs=ALL-UNNAMED",
				"-Djdk.io.File.allowDeleteReadOnlyFiles=true",
				"-classpath", "*", bootstrapClass, 
				command);
		cmdline.addArgs(commandArgs);
		cmdline.workingDir(new File(upgradeDir, "boot"));
		return cmdline;
	}
	
	private String prefixUpgradeTargetLog(String line) {
		return ">>> " + line;
	}
	
	private String getDialect(File installDir) {
		String dialect = System.getenv(DIALECT.replace('.', '_'));
		if (dialect == null) {
			File file = new File(installDir, "conf/hibernate.properties"); 
			dialect = FileUtils.loadProperties(file).getProperty(DIALECT);
		}
		return dialect;
	}
	
	private Properties loadReleaseProps(File releasePropsFile) {
		if (releasePropsFile.exists())
			return FileUtils.loadProperties(releasePropsFile);
		else
			return new Properties();
	}
	
	private DataVersion getDataVersion(File upgradeDir) {
		var dataVersion = new DataVersion();

		buildCommandline(upgradeDir, "check-data-version").execute(new LineConsumer() {

			 @Override
			 public void consume(String line) {
				if (line.startsWith("Data version: ")) {
					var value = parseInt(line.substring("Data version: ".length()));
					dataVersion.app = dataVersion.db = value;
				} else if (line.contains("Database is not populated yet")) {
					dataVersion.db = 0;
				} else if (line.contains("Data version mismatch")) {
					var temp = StringUtils.substringAfter(line, "app data version: ");
					var appDataVersion = parseInt(StringUtils.substringBefore(temp, ","));
					temp = StringUtils.substringAfter(line, "db data version: ");
					var dbDataVersion = parseInt(StringUtils.substringBefore(temp, ")"));
					dataVersion.app = appDataVersion;
					dataVersion.db = dbDataVersion;
				} else {
					logger.info(prefixUpgradeTargetLog(line));
				}
			 }

		 }, new LineConsumer() {

			 @Override
			 public void consume(String line) {
				 logger.error(prefixUpgradeTargetLog(line));
			 }
			 
		});
		
		return dataVersion;
	}
	
	@Override
	public void start() {
		SecurityUtils.bindAsSystem();
		
		if (Bootstrap.command.getArgs().length == 0) {
			logger.error("Missing upgrade target parameter. Usage: {} <{} installation directory>",
					Bootstrap.command.getScript(), interpolate("${productName}"));
			System.exit(1);
		}
		
		upgradeDir = new File(Bootstrap.command.getArgs()[0]);
		if (!upgradeDir.isAbsolute() && System.getenv("WRAPPER_INIT_DIR") != null)
			upgradeDir = new File(System.getenv("WRAPPER_INIT_DIR"), upgradeDir.getPath());
		
		if (!upgradeDir.exists()) {
			logger.error("Unable to find directory: {}", upgradeDir.getAbsolutePath());
			System.exit(1);
		} else if (!upgradeDir.isDirectory()) {
			logger.error("A directory is expected: {}", upgradeDir.getAbsolutePath());
			System.exit(1);
		}
		
		boolean isEmpty = true;
		for (File file: upgradeDir.listFiles()) {
			if (!file.getName().equals("lost+found") 
					&& !file.getName().equals("site") 
					&& !file.getName().equals("oem")
					&& !file.getName().equals("conf") // conf/trust-certs might be mounted
					&& !file.getName().startsWith(".")) {
				isEmpty = false;
				break;
			}
		}
		if (!isEmpty) {
			if (!new File(upgradeDir, "boot").exists()) {
				logger.error("Invalid {} installation directory: {}, make sure you are specifying the top level "
						+ "installation directory (it contains sub directories such as \"bin\", \"boot\", \"conf\", etc)",
						interpolate("${productName}"), upgradeDir.getAbsolutePath());
				System.exit(1);
			}

			Properties releaseProps = loadReleaseProps(new File(Bootstrap.installDir, RELEASE_PROPS_FILE));
			Properties oldReleaseProps = loadReleaseProps(new File(upgradeDir, RELEASE_PROPS_FILE));

			if (!releaseProps.equals(oldReleaseProps)) {
				var inDocker = new File(upgradeDir, "IN_DOCKER").exists();				
				logger.info("Upgrading {}...", upgradeDir.getAbsolutePath());

				if (OneDev.isServerRunning(upgradeDir)) {
					logger.error("Please stop server before upgrading");
					System.exit(1);
				}

				File statusDir = new File(upgradeDir, "status");
				if (statusDir.exists())
					FileUtils.cleanDir(statusDir);

				try {
					if (new File(upgradeDir, "sampledb").exists()
							&& !new File(upgradeDir, "internaldb").exists()) {
						FileUtils.moveDirectory(
								new File(upgradeDir, "sampledb"),
								new File(upgradeDir, "internaldb"));
					}

					File hibernatePropsFile = new File(upgradeDir, "conf/hibernate.properties");
					String hibernateProps = FileUtils.readFileToString(hibernatePropsFile, UTF_8);
					if (hibernateProps.contains("sampledb")) {
						hibernateProps = Strings.CS.replace(hibernateProps, "sampledb", "internaldb");
						writeStringToFile(hibernatePropsFile, hibernateProps, UTF_8);
					}
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
				
				try {
					var repositoryUpgrades = getRepositoryUpgrades(oldReleaseProps);
					var callable = new Callable<Void>() {
						@Override
						public Void call() {
							var newAppDataVersion = parseInt(MigrationHelper.getVersion(DataMigrator.class));
							var dataVersion = getDataVersion(upgradeDir);
							var oldAppDataVersion = dataVersion.app;
							var dbDataVersion = dataVersion.db;
							if (dbDataVersion == 0) 
								throw new ExplicitException("Unable to upgrade specified installation as database is not populated yet");
							if (dbDataVersion == -1) 
								throw new ExplicitException("Unable to upgrade specified installation due to above error");
							if (dbDataVersion != oldAppDataVersion && dbDataVersion != newAppDataVersion) 
								throw new ExplicitException("Unable to upgrade specified installation as data version of application and database is not the same");
							if (newAppDataVersion < oldAppDataVersion) 
								throw new ExplicitException(interpolate("${productName} program is too old, please use a newer version"));
							
							String timestamp = DateTimeFormat.forPattern(BACKUP_DATETIME_FORMAT).print(new DateTime());
							File programBackup = new File(upgradeDir, "site/program-backup/" + timestamp);
							FileUtils.createDir(programBackup);

							logger.info("Backing up old program files as {}...", programBackup.getAbsolutePath());
							try {
								for (File each : upgradeDir.listFiles()) {
									if (each.isFile()) {
										FileUtils.copyFileToDirectory(each, programBackup);
									} else if (!each.getName().equals("temp")
											&& !each.getName().equals("site")
											&& !each.getName().equals("internaldb")) {
										FileUtils.copyDirectoryToDirectory(each, programBackup);
									}
								}
							} catch (IOException e) {
								throw new RuntimeException(e);
							}
							restoreExecutables(programBackup);

							File dbBackupFile = new File(upgradeDir, "site/" + DB_BACKUP_DIR + "/" + timestamp + ".zip");
							boolean isHSQL = HibernateConfig.isHSQLDialect(getDialect(upgradeDir));
							boolean failed = false;
							boolean dbChanged = false;
							boolean dbCleaned = false;
							try {
								if (dbDataVersion != newAppDataVersion) {
									logger.info("Backing up database as {}...", dbBackupFile.getAbsolutePath());

									FileUtils.createDir(dbBackupFile.getParentFile());

									int ret = buildCommandline(upgradeDir, "backup-db", dbBackupFile.getAbsolutePath()).execute(new LineConsumer() {

										@Override
										public void consume(String line) {
											logger.info(prefixUpgradeTargetLog(line));
										}

									}, new LineConsumer() {

										@Override
										public void consume(String line) {
											logger.error(prefixUpgradeTargetLog(line));
										}

									}).getReturnCode();

									if (ret == 0) {
										dbChanged = true;
										if (isHSQL) {
											FileUtils.deletePath(new File(upgradeDir, "internaldb"), 3);
										} else {
											logger.info("Cleaning database with old program...");

											ret = buildCommandline(upgradeDir, "clean-db").execute(new LineConsumer() {

												@Override
												public void consume(String line) {
													logger.info(prefixUpgradeTargetLog(line));
												}

											}, new LineConsumer() {

												@Override
												public void consume(String line) {
													logger.error(prefixUpgradeTargetLog(line));
												}

											}).getReturnCode();
										}
										if (ret == 0)
											dbCleaned = true;
									}

									if (ret == 0) {
										logger.info("Updating program files...");
										updateProgramFiles(upgradeDir, oldAppDataVersion);

										logger.info("Restoring database with new program...");
										ret = buildCommandline(upgradeDir, "restore-db", dbBackupFile.getAbsolutePath()).execute(new LineConsumer() {

											@Override
											public void consume(String line) {
												logger.info(prefixUpgradeTargetLog(line));
											}

										}, new LineConsumer() {

											@Override
											public void consume(String line) {
												logger.error(prefixUpgradeTargetLog(line));
											}

										}).getReturnCode();
									}

									if (ret != 0) {
										logger.error("Failed to upgrade {}", upgradeDir.getAbsolutePath());
										dbCleaned = getDataVersion(upgradeDir).db == 0;
										failed = true;
									} else {
										dbCleaned = false;
									}
								} else {
									logger.info("Copying new program files into {}...", upgradeDir.getAbsolutePath());
									updateProgramFiles(upgradeDir, oldAppDataVersion);
								}
								// Each node upgrades its local repositories against the upgraded database.
								if (!failed && !repositoryUpgrades.isEmpty())
									upgradeRepositories(upgradeDir, repositoryUpgrades);
							} catch (Exception e) {
								logger.error("Error upgrading " + upgradeDir.getAbsolutePath(), e);
								failed = true;
							}

							if (failed) {
								if (dbChanged && !dbCleaned) {
									logger.info("Cleaning database with new program...");
									try {
										buildCommandline(upgradeDir, "clean-db").execute(new LineConsumer() {

											@Override
											public void consume(String line) {
												logger.info(prefixUpgradeTargetLog(line));
											}

										}, new LineConsumer() {

											@Override
											public void consume(String line) {
												logger.error(prefixUpgradeTargetLog(line));
											}

										}).checkReturnCode();

										dbCleaned = true;
									} catch (Exception e) {
										logger.error("Error cleaning database", e);
									}
								}

								boolean programRestored = false;
								logger.info("Restoring old program files...");
								try {
									FileUtils.deletePath(new File(upgradeDir, "oem"));
									for (File file : programBackup.listFiles()) {
										if (!file.getName().equals("site"))
											restoreProgramFiles(file, new File(upgradeDir, file.getName()));
									}

									if (oldAppDataVersion <= 102)
										FileUtils.createDir(new File(upgradeDir, "site/assets/root"));

									restoreExecutables(upgradeDir);
									FileUtils.deletePath(programBackup);

									logger.info("Old program files restored");
									programRestored = true;
								} catch (Exception e) {
									logger.error("Error restoring old program files", e);
									logger.warn("Please restore manually from \"{}\"", programBackup.getAbsolutePath());
								}

								if (programRestored && dbChanged && dbCleaned) {
									logger.info("Restoring old database...");
									try {
										buildCommandline(upgradeDir, "restore-db", dbBackupFile.getAbsolutePath()).execute(new LineConsumer() {

											@Override
											public void consume(String line) {
												logger.info(prefixUpgradeTargetLog(line));
											}

										}, new LineConsumer() {

											@Override
											public void consume(String line) {
												logger.error(prefixUpgradeTargetLog(line));
											}

										}).checkReturnCode();

										logger.info("Old database restored");
										dbChanged = false;
									} catch (Exception e) {
										logger.error("Error restoring old database", e);
									}
								}
								
								StringBuilder errorMessage = new StringBuilder(String.format("!! Failed to upgrade %s", upgradeDir.getAbsolutePath()));
								if (dbChanged) {
									if (inDocker)
										errorMessage.append(interpolate("\n${productName} is unable to restore old database, please do it manually by first resetting it (delete and create), and then exec into the container to run below command:"));
									else
										errorMessage.append(interpolate("\n${productName} is unable to restore old database, please do it manually by first resetting it (delete and create), and then running below command:"));
									if (SystemUtils.IS_OS_WINDOWS) 
										errorMessage.append("\n" + upgradeDir.getAbsolutePath() + File.separator + "bin" + File.separator + "restore-db.bat " + dbBackupFile.getAbsolutePath());
									else 
										errorMessage.append("\n" + upgradeDir.getAbsolutePath() + File.separator + "bin" + File.separator + "restore-db.sh " + dbBackupFile.getAbsolutePath());
								}
								throw new ExplicitException(errorMessage.toString());
							} else {
								logger.info("Successfully upgraded {}", upgradeDir.getAbsolutePath());
								FileUtils.deletePath(programBackup);
							}
							return null;
						}
					};
					
					var maintenanceFile = OneDev.getMaintenanceFile(upgradeDir);
					FileUtils.touchFile(maintenanceFile);
					MaintenanceProbeServer.start(upgradeDir);
					try {
						var hibernateConfig = new HibernateConfig(upgradeDir);
						if (!hibernateConfig.isHSQLDialect()) {
							try (var conn = openConnection(hibernateConfig)) {
								callWithLock(conn, () -> callable.call());
							}
						} else {
							callable.call();
						}
					} finally {
						FileUtils.deletePath(maintenanceFile);
					}
					System.exit(0);
				} catch (Exception e) {
					var explicitException = ExceptionUtils.find(e, ExplicitException.class);
					if (explicitException != null)
						logger.error(e.getMessage());
					else 
						logger.error("Error upgrading '" + upgradeDir.getAbsolutePath() + "'", e);
					if (inDocker) {
						logger.info("*** After solving the problem, please restart container with correct image ***");
						// loop here to make container active so that user can exec into the container to 
						// solve problem
						while (true) {
							try {
								Thread.sleep(5000);
							} catch (InterruptedException ex) {
								break;
							}
						}
					}
					System.exit(1);
				}
			} else {
				logger.info("Successfully checked {}", upgradeDir.getAbsolutePath());
				System.exit(0);
			}
		} else {
			logger.info("Populating {}...", upgradeDir.getAbsolutePath());
			
			if (OneDev.isServerRunning(Bootstrap.installDir)) {
				logger.error("Please stop server before populating");
				System.exit(1);
			}

			try {
				FileUtils.deletePath(new File(upgradeDir, "oem"));
				FileUtils.copyDirectory(Bootstrap.installDir, upgradeDir);
				FileUtils.cleanDir(new File(upgradeDir, "logs"));
				restoreExecutables(upgradeDir);
				logger.info("Successfully populated {}", upgradeDir.getAbsolutePath());
				System.exit(0);
			} catch (Exception e) {
				logger.error("!! Error populating " + upgradeDir.getAbsolutePath(), e);
				for (var file : upgradeDir.listFiles())
					FileUtils.deletePath(file);
				System.exit(1);
			}
		}
	}
	
	@FunctionalInterface
	private interface RepositoryUpgrade {
		// Return true if the repository changed and needs to be synced to other nodes.
		boolean apply(Connection connection, long projectId, Repository repository) throws SQLException, IOException;
	}

	private List<RepositoryUpgrade> getRepositoryUpgrades(Properties oldReleaseProps) throws ParseException {
		var oldVersion = new SemanticVersion(oldReleaseProps.getProperty("version", "0.0.0"));
		var upgrades = new ArrayList<RepositoryUpgrade>();
		// Register upgrades in release order. Each step must be safe to retry.
		if (new SemanticVersion("17.2.12").isUpdateFor(oldVersion))
			upgrades.add(this::upgradePullRequestUpdateRefs);
		return upgrades;
	}

	private void upgradeRepositories(File upgradeDir, List<RepositoryUpgrade> upgrades) throws SQLException, IOException {
		var projectsDir = new File(upgradeDir, "site/projects");
		if (!projectsDir.exists())
			return;

		logger.info("Upgrading project repositories...");
		var config = new HibernateConfig(upgradeDir);
		try (var connection = openConnection(config)) {
			for (var projectDir : projectsDir.listFiles()) {
				var gitDir = new File(projectDir, "git");
				if (!NumberUtils.isDigits(projectDir.getName()) || !GitUtils.isValid(gitDir))
					continue;
				var projectId = Long.parseLong(projectDir.getName());
				try (var repository = new FileRepository(gitDir)) {
					var changed = false;
					for (var upgrade : upgrades)
						changed |= upgrade.apply(connection, projectId, repository);
					if (changed)
						SiteSyncUtils.bumpVersions(projectDir, gitDir);
				}
			}
		}
	}

	private boolean upgradePullRequestUpdateRefs(Connection connection, long projectId, Repository repository)
			throws SQLException, IOException {
		resolvePullRequestUpdateTargets(connection, projectId, repository);
		var sql = """
				select u.o_id, u.o_headCommitHash, u.o_targetHeadCommitHash
				from o_PullRequestUpdate u join o_PullRequest p on u.o_request_id = p.o_id
				where p.o_targetProject_id = ?
				""";
		var changed = false;
		try (var statement = connection.prepareStatement(sql)) {
			statement.setLong(1, projectId);
			try (var rows = statement.executeQuery()) {
				while (rows.next()) {
					var prefix = PullRequestUpdate.REFS_PREFIX + rows.getLong(1);
					if (repository.exactRef(prefix) != null) {
						var result = repository.renameRef(prefix, prefix + "/head").rename();
						if (result != RefUpdate.Result.RENAMED)
							throw new IOException("Unable to rename " + prefix + " in " + repository.getDirectory() + ": " + result);
						changed = true;
					} else {
						changed |= addMissingRef(repository, prefix + "/head", rows.getString(2));
					}
					changed |= addMissingRef(repository, prefix + "/target", rows.getString(3));
				}
			}
		}
		return changed;
	}

	private void resolvePullRequestUpdateTargets(Connection connection, long projectId, Repository repository)
			throws SQLException, IOException {
		// Keep the pre-merge target for merged PRs and only replace migration defaults.
		// Another node may already have resolved the target in the shared database.
		var sql = """
				select u.o_id, p.o_targetBranch, u.o_targetHeadCommitHash
				from o_PullRequestUpdate u join o_PullRequest p on u.o_request_id = p.o_id
				where p.o_targetProject_id = ?
				  and (p.o_status <> ? or p.o_PREVIEW_LANDING_COMMIT is null)
				  and u.o_targetHeadCommitHash = coalesce(p.o_PREVIEW_LANDING_COMMIT, u.o_headCommitHash)
				""";
		var tips = new HashMap<String, String>();
		try (var select = connection.prepareStatement(sql);
			 var update = connection.prepareStatement("update o_PullRequestUpdate set o_targetHeadCommitHash = ? where o_id = ?")) {
			select.setLong(1, projectId);
			select.setInt(2, PullRequest.Status.MERGED.ordinal());
			int pending = 0;
			try (var rows = select.executeQuery()) {
				while (rows.next()) {
					var branch = rows.getString(2);
					if (!tips.containsKey(branch)) {
						var ref = repository.exactRef(GitUtils.branch2ref(branch));
						tips.put(branch, ref != null ? ref.getObjectId().name() : null);
					}
					var tip = tips.get(branch);
					if (tip != null && !tip.equals(rows.getString(3))) {
						update.setString(1, tip);
						update.setLong(2, rows.getLong(1));
						update.addBatch();
						if (++pending == 1000) {
							update.executeBatch();
							pending = 0;
						}
					}
				}
			}
			if (pending != 0)
				update.executeBatch();
		}
	}

	private boolean addMissingRef(Repository repository, String name, String hash) throws IOException {
		if (repository.exactRef(name) != null)
			return false;
		var id = ObjectId.fromString(hash);
		if (!repository.getObjectDatabase().has(id)) {
			logger.warn("Unable to create {} in {} as commit {} is missing", name, repository.getDirectory(), hash);
			return false;
		}
		var update = repository.updateRef(name);
		update.setNewObjectId(id);
		GitUtils.updateRef(update);
		return true;
	}

	private void restoreProgramFiles(File srcFile, File destFile) {
		if (srcFile.isDirectory()) {
			if (destFile.isDirectory()) {
				for (var destChildFile: destFile.listFiles()) {
					var srcChildFile = new File(srcFile, destChildFile.getName());
					if (!srcChildFile.exists()) {
						FileUtils.deletePath(destChildFile);
					}
				}
			} else {
				if (destFile.isFile())
					FileUtils.deletePath(destFile);
				FileUtils.createDir(destFile);
			}
			for (var srcChildFile: srcFile.listFiles())
				restoreProgramFiles(srcChildFile, new File(destFile, srcChildFile.getName()));
		} else try {
			if (destFile.isDirectory())
				FileUtils.deletePath(destFile);
			if (destFile.exists()) {
				if (destFile.canWrite())
					FileUtils.copyFile(srcFile, destFile);
				else if (!Arrays.equals(FileUtils.readFileToByteArray(srcFile), FileUtils.readFileToByteArray(destFile)))
					throw new ExplicitException("Readonly file has been changed during upgrade: " + destFile.getAbsolutePath());
			} else {
				FileUtils.copyFile(srcFile, destFile);
			}
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}
	
	protected void updateProgramFiles(File upgradeDir, int oldAppDataVersion) {
		var sourceOemDir = new File(Bootstrap.installDir, "oem");
		var targetOemDir = new File(upgradeDir, "oem");
		FileUtils.deletePath(targetOemDir);
		if (sourceOemDir.exists())
			cleanAndCopy(sourceOemDir, targetOemDir);

		cleanAndCopy(new File(Bootstrap.installDir, "3rdparty-licenses"), new File(upgradeDir, "3rdparty-licenses"));

		File siteServerScriptFile = new File(upgradeDir, "bin/server.sh");
		for (File file: Bootstrap.getBinDir().listFiles()) {
			if (!file.getName().endsWith(".pid") && !file.getName().endsWith(".status")) {
				try {
					String serverScript = null;
					if (file.getName().equals("server.sh")) {
						serverScript = FileUtils.readFileToString(file, Charset.defaultCharset());
						
						String siteRunAsUserLine = null;
						for (String line: (List<String>)FileUtils.readLines(siteServerScriptFile, Charset.defaultCharset())) {
							if (line.contains("RUN_AS_USER")) {
								siteRunAsUserLine = line;
								break;
							}
						}
						if (siteRunAsUserLine != null) {
							String runAsUserLine = null;
							for (String line: (List<String>)FileUtils.readLines(file, Charset.defaultCharset())) {
								if (line.contains("RUN_AS_USER")) {
									runAsUserLine = line;
									break;
								}
							}
							if (runAsUserLine != null) 
								serverScript = Strings.CS.replace(serverScript, runAsUserLine, siteRunAsUserLine);
						}
						
						String siteFilesToSourceLine = null;
						for (String line: (List<String>)FileUtils.readLines(siteServerScriptFile, Charset.defaultCharset())) {
							if (line.contains("FILES_TO_SOURCE") && !line.startsWith("#")) {
								siteFilesToSourceLine = line;
								break;
							}
						}
						if (siteFilesToSourceLine != null) {
							String filesToSourceLine = null;
							for (String line: (List<String>)FileUtils.readLines(file, Charset.defaultCharset())) {
								if (line.contains("FILES_TO_SOURCE") && !line.startsWith("#")) {
									filesToSourceLine = line;
									break;
								}
							}
							if (filesToSourceLine != null) 
								serverScript = Strings.CS.replace(serverScript, filesToSourceLine, siteFilesToSourceLine);
						}
					}
					if (serverScript != null)
						writeStringToFile(siteServerScriptFile, serverScript, Charset.defaultCharset());
					else 
						FileUtils.copyFile(file, new File(upgradeDir, "bin/" + file.getName()));
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
			}
		}

		if (new File(upgradeDir, "bin/apply_db_constraints.bat").exists())
			FileUtils.deletePath(new File(upgradeDir, "bin/apply_db_constraints.bat"));
		if (new File(upgradeDir, "bin/apply_db_constraints.sh").exists())
			FileUtils.deletePath(new File(upgradeDir, "bin/apply_db_constraints.sh"));
		if (new File(upgradeDir, "bin/backup.bat").exists())
			FileUtils.deletePath(new File(upgradeDir, "bin/backup.bat"));
		if (new File(upgradeDir, "bin/backup.sh").exists())
			FileUtils.deletePath(new File(upgradeDir, "bin/backup.sh"));
		if (new File(upgradeDir, "bin/restore.bat").exists())
			FileUtils.deletePath(new File(upgradeDir, "bin/restore.bat"));
		if (new File(upgradeDir, "bin/restore.sh").exists())
			FileUtils.deletePath(new File(upgradeDir, "bin/restore.sh"));
		if (new File(upgradeDir, "bin/reset_admin_password.bat").exists())
			FileUtils.deletePath(new File(upgradeDir, "bin/reset_admin_password.bat"));
		if (new File(upgradeDir, "bin/reset_admin_password.sh").exists())
			FileUtils.deletePath(new File(upgradeDir, "bin/reset_admin_password.sh"));
		
		FileUtils.deletePath(new File(upgradeDir, "status"));
		
		cleanAndCopy(Bootstrap.getBootDir(), new File(upgradeDir, "boot"));
		cleanAndCopy(new File(Bootstrap.installDir, "agent"), new File(upgradeDir, "agent"));
		
		cleanAndCopy(Bootstrap.getLibDir(), new File(upgradeDir, "lib"));

		FileUtils.createDir(new File(upgradeDir, "site/assets"));
		if (!new File(upgradeDir, "site/assets/prefetch.json").exists()) {
			try {
				FileUtils.copyFile(
						new File(Bootstrap.getSiteDir(), "assets/prefetch.json"),
						new File(upgradeDir, "site/assets/prefetch.json"));
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
		if (new File(upgradeDir, "site/robots.txt").exists()) {
			try {
				FileUtils.copyFile(
						new File(upgradeDir, "site/robots.txt"), 
						new File(upgradeDir, "site/assets/robots.txt"));
				FileUtils.deletePath(new File(upgradeDir, "site/robots.txt"));
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
		if (new File(upgradeDir, "site/logo.png").exists()) {
			try {
				FileUtils.copyFile(
						new File(upgradeDir, "site/logo.png"), 
						new File(upgradeDir, "site/assets/logo.png"));
				FileUtils.deletePath(new File(upgradeDir, "site/logo.png"));
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
		if (new File(upgradeDir, "site/avatars").exists()) {
			try {
				FileUtils.copyDirectory(
						new File(upgradeDir, "site/avatars"), 
						new File(upgradeDir, "site/assets/avatars"));
				FileUtils.deletePath(new File(upgradeDir, "site/avatars"));
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
		for (File file: new File(Bootstrap.getSiteDir(), "assets/avatars").listFiles()) {
			if (file.isFile()) {
				try {
					FileUtils.copyFileToDirectory(file, new File(upgradeDir, "site/assets/avatars"));
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
			}
		}
		File uploadedDir = new File(upgradeDir, "site/assets/avatars/uploaded");
		File userUploadsDir = new File(uploadedDir, "users"); 
		if (uploadedDir.exists() && !userUploadsDir.exists()) {
			FileUtils.createDir(userUploadsDir);
			for (File file: uploadedDir.listFiles()) {
				if (file.isFile()) {
					try {
						FileUtils.moveFileToDirectory(file, userUploadsDir, false);
					} catch (IOException e) {
						throw new RuntimeException(e);
					}
				}
			}
		}
		
		if (oldAppDataVersion <= 102) {
			File assetsRootDir = new File(upgradeDir, "site/assets/root");
			FileUtils.createDir(assetsRootDir);
			if (new File(upgradeDir, "site/assets/robots.txt").exists()) {
				try {
					FileUtils.copyFile(
							new File(upgradeDir, "site/assets/robots.txt"), 
							new File(assetsRootDir, "robots.txt"));
					FileUtils.deletePath(new File(upgradeDir, "site/assets/robots.txt"));
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
			}
	
			for (File file: assetsRootDir.listFiles()) {
				try {
					FileUtils.moveToDirectory(file, new File(upgradeDir, "site/assets"), true);
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
			}
			
			FileUtils.deletePath(assetsRootDir);
			
			File usersDir = new File(upgradeDir, "site/users");
			if (usersDir.exists()) {
				for (File file: usersDir.listFiles()) {
					File oldVisitInfoDir = new File(file, "info");
					File projectDir = new File(upgradeDir, "site/projects/" + file.getName());
					if (oldVisitInfoDir.exists() && projectDir.exists()) {
						File newVisitInfoDir = new File(projectDir, "info/visit");
						FileUtils.createDir(newVisitInfoDir.getParentFile());
						FileUtils.deletePath(newVisitInfoDir);
						try {
							FileUtils.moveDirectory(oldVisitInfoDir, newVisitInfoDir);
						} catch (IOException e) {
							throw new RuntimeException(e);
						}
					}
				}
				FileUtils.deletePath(usersDir);
			}
			FileUtils.deletePath(new File(upgradeDir, "site/info"));
		}

		var directoryVersion = ".onedev-directory-version";
		if (oldAppDataVersion <= 118) {
			logger.info("Upgrading build storage directory...");
			var projectsDir = new File(upgradeDir, "site/projects");
			if (projectsDir.exists()) {
				for (var projectDir : projectsDir.listFiles()) {
					if (projectDir.getName().equals(directoryVersion))
						continue;
					logger.info("Processing project with id '" + projectDir.getName() + "'...");
					var buildsDir = new File(projectDir, "builds");
					if (buildsDir.exists()) {
						for (var buildDir : buildsDir.listFiles()) {
							if (!NumberUtils.isDigits(buildDir.getName()))
								continue;
							var buildNumber = parseInt(buildDir.getName());
							File suffixDir = new File(buildsDir, String.format("s%03d", buildNumber % 1000));
							FileUtils.createDir(suffixDir);
							var newBuildDir = new File(suffixDir, valueOf(buildNumber));
							if (!newBuildDir.exists()) {
								try {
									FileUtils.moveDirectory(buildDir, newBuildDir);
								} catch (IOException e) {
									throw new RuntimeException(e);
								}
							}
							if (buildDir.exists()) {
								try {
									FileUtils.copyDirectory(buildDir, newBuildDir);
								} catch (IOException e) {
									throw new RuntimeException(e);
								}
								FileUtils.deletePath(buildDir);
							}
						}
					}
				}
				for (var projectDir : projectsDir.listFiles()) {
					if (projectDir.getName().equals(directoryVersion))
						continue;
					var buildsDir = new File(projectDir, "builds");
					try {
						writeStringToFile(new File(projectDir, directoryVersion), "10000", UTF_8);
						var attachmentDir = new File(projectDir, "attachment");
						if (attachmentDir.exists()) {
							writeStringToFile(new File(attachmentDir, directoryVersion), "10000", UTF_8);
							var permanentDir = new File(attachmentDir, "permanent");
							if (permanentDir.exists()) {
								writeStringToFile(new File(permanentDir, directoryVersion), "10000", UTF_8);
								for (var prefixDir : permanentDir.listFiles()) {
									if (prefixDir.getName().equals(directoryVersion))
										continue;
									writeStringToFile(new File(prefixDir, directoryVersion), "10000", UTF_8);
									for (var groupDir : prefixDir.listFiles()) {
										if (groupDir.getName().equals(directoryVersion))
											continue;
										writeStringToFile(new File(groupDir, directoryVersion), "10000", UTF_8);
									}
								}
							}
						}
						var gitDir = new File(projectDir, "git");
						if (gitDir.exists())
							writeStringToFile(new File(gitDir, directoryVersion), "10000", UTF_8);
						var siteDir = new File(projectDir, "site");
						if (siteDir.exists())
							writeStringToFile(new File(siteDir, directoryVersion), "10000", UTF_8);
						if (buildsDir.exists()) {
							writeStringToFile(new File(buildsDir, directoryVersion), "10000", UTF_8);
							for (var suffixDir : buildsDir.listFiles()) {
								if (suffixDir.getName().equals(directoryVersion))
									continue;
								writeStringToFile(new File(suffixDir, directoryVersion), "10000", UTF_8);
								for (var buildDir : suffixDir.listFiles()) {
									if (buildDir.getName().equals(directoryVersion))
										continue;
									writeStringToFile(new File(buildDir, directoryVersion), "10000", UTF_8);
									var artifactsDir = new File(buildDir, "artifacts");
									if (artifactsDir.exists())
										writeStringToFile(new File(artifactsDir, directoryVersion), "10000", UTF_8);
									var markdownDir = new File(buildDir, "markdown");
									if (markdownDir.exists())
										writeStringToFile(new File(markdownDir, directoryVersion), "10000", UTF_8);
									var pullRequestMarkdownDir = new File(buildDir, "pull-request-markdown");
									if (pullRequestMarkdownDir.exists())
										writeStringToFile(new File(pullRequestMarkdownDir, directoryVersion), "10000", UTF_8);
									var unitTestDir = new File(buildDir, "unit-test");
									if (unitTestDir.exists())
										writeStringToFile(new File(unitTestDir, directoryVersion), "10000", UTF_8);
									var problemDir = new File(buildDir, "problem");
									if (problemDir.exists())
										writeStringToFile(new File(problemDir, directoryVersion), "10000", UTF_8);
									var coverageDir = new File(buildDir, "coverage");
									if (coverageDir.exists())
										writeStringToFile(new File(coverageDir, directoryVersion), "10000", UTF_8);
								}
							}
						}
					} catch (IOException e) {
						throw new RuntimeException(e);
					}
				}
			}
		}
		
		if (oldAppDataVersion < 142) {
			try {
				FileUtils.copyFile(
						new File(Bootstrap.getSiteDir(), "assets/robots.txt"), 
						new File(upgradeDir, "site/assets/robots.txt"));
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}

		if (oldAppDataVersion < 155) {
			try {
				if (new File(upgradeDir, "site/assets/logo.png").exists()) {
					FileUtils.copyFile(
							new File(upgradeDir, "site/assets/logo.png"),
							new File(upgradeDir, "site/assets/logo-dark.png"));
				}
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}

		if (oldAppDataVersion < 226) {
			logger.info("Removing obsolete workspace user data...");
			var usersDir = new File(upgradeDir, "site/users");
			if (usersDir.exists()) {
				for (var userDir : usersDir.listFiles()) {
					if (userDir.isDirectory()) {
						var workspaceDataDir = new File(userDir, "workspace-data");
						if (workspaceDataDir.exists())
							FileUtils.deletePath(workspaceDataDir);
					}
				}
			}
		}
		
		if (oldAppDataVersion <= 245) {
			logger.info("Removing obsolete workspace logs...");
			var projectsDir = new File(upgradeDir, "site/projects");
			if (projectsDir.exists()) {
				for (var projectDir : projectsDir.listFiles()) {
					if (projectDir.isDirectory()) {
						var workspaceLogsDir = new File(projectDir, "workspace-logs");
						if (workspaceLogsDir.exists())
							FileUtils.deletePath(workspaceLogsDir);
					}
				}
			}
		}

		if (oldAppDataVersion < 250) {
			logger.info("Moving published sites into the public site directory...");
			var projectsDir = new File(upgradeDir, "site/projects");
			if (projectsDir.exists()) {
				for (var projectDir : projectsDir.listFiles()) {
					var legacyDir = new File(projectDir, "site");
					var files = legacyDir.listFiles(file -> !SiteSyncUtils.isVersionFile(file));
					if (files != null && files.length != 0) {
						var sitesDir = new File(projectDir, Project.SITES_DIR);
						FileUtils.createDir(sitesDir);
						try {
							var versionFile = new File(legacyDir, SiteSyncUtils.FILE_VERSION);
							if (versionFile.exists())
								Files.copy(versionFile.toPath(), new File(sitesDir, SiteSyncUtils.FILE_VERSION).toPath(),
										StandardCopyOption.REPLACE_EXISTING);
							FileUtils.moveDirectory(legacyDir, new File(sitesDir, Project.PUBLIC_SITE));
						} catch (IOException e) {
							throw new RuntimeException(e);
						}
					}
				}
			}
		}

		try {
			File wrapperConfFile = new File(upgradeDir, "conf/wrapper.conf");
			String wrapperConf = FileUtils.readFileToString(wrapperConfFile, UTF_8);
			wrapperConf = migrateWrapperConf(wrapperConf);
			wrapperConf = Strings.CS.replace(wrapperConf, "com.gitplex.commons.bootstrap.Bootstrap", 
					"io.onedev.commons.launcher.bootstrap.Bootstrap");
			wrapperConf = Strings.CS.replace(wrapperConf, "com.gitplex.launcher.bootstrap.Bootstrap", 
					"io.onedev.commons.launcher.bootstrap.Bootstrap");
			wrapperConf = Strings.CS.replace(wrapperConf, "com.turbodev.launcher.bootstrap.Bootstrap", 
					"io.onedev.commons.launcher.bootstrap.Bootstrap");
			wrapperConf = Strings.CS.replace(wrapperConf, "io.onedev.launcher.bootstrap.Bootstrap", 
					"io.onedev.commons.launcher.bootstrap.Bootstrap");
			wrapperConf = Strings.CS.replace(wrapperConf, "io.onedev.commons.launcher.bootstrap.Bootstrap", 
					"io.onedev.commons.bootstrap.Bootstrap");
			wrapperConf = Strings.CS.replace(wrapperConf, "wrapper.pidfile=../status/onedev.pid", "");
			wrapperConf = Strings.CS.replace(wrapperConf, "-XX:+IgnoreUnrecognizedVMOptions", 
					"--add-opens=java.base/sun.nio.ch=ALL-UNNAMED");
			if (!wrapperConf.contains("java.base/jdk.internal.ref=ALL-UNNAMED")) {
				wrapperConf += ""
						+ "\r\nwrapperConfwrapper.java.additional.30=--add-modules=java.se" 
						+ "\r\nwrapper.java.additional.31=--add-exports=java.base/jdk.internal.ref=ALL-UNNAMED" 
						+ "\r\nwrapper.java.additional.32=--add-opens=java.management/sun.management=ALL-UNNAMED"
						+ "\r\nwrapper.java.additional.33=--add-opens=jdk.management/com.sun.management.internal=ALL-UNNAMED";
			}
			if (!wrapperConf.contains("java.base/sun.nio.fs=ALL-UNNAMED")) {
				wrapperConf += "\r\nwrapper.java.additional.50=--add-opens=java.base/sun.nio.fs=ALL-UNNAMED";
			}
			
			if (!wrapperConf.contains("wrapper.disable_console_input")) 
				wrapperConf += "\r\nwrapper.disable_console_input=TRUE";

			wrapperConf = wrapperConf.replaceAll("\r\n(\r\n)+\r\n", "\r\n\r\n");
			wrapperConf = wrapperConf.replaceAll("\n(\n)+\n", "\n\n");
			wrapperConf = wrapperConf.replace(
					"wrapperConfwrapper.java.additional.30=--add-modules=java.se", 
					"wrapper.java.additional.30=--add-modules=java.se");

			if (!wrapperConf.contains("-Djdk.io.File.allowDeleteReadOnlyFiles=true")) {
				wrapperConf += lineSeparator() + "wrapper.java.additional.150=-Djdk.io.File.allowDeleteReadOnlyFiles=true";
			}
			
			wrapperConf = wrapperConf.replace("wrapper.java.version.min=11", "wrapper.java.version.min=17");
			wrapperConf = wrapperConf.replace("Java version 11", "Java version 17");
			wrapperConf = wrapperConf.replace("Java 11 or higher", "Java 17 or higher");
			
			var lines = Splitter.on('\n').trimResults().splitToList(wrapperConf);
			if (lines.stream().noneMatch(it -> it.contains("-XX:MaxRAMPercentage"))) {
				lines = new ArrayList<>(lines);
				lines.removeIf(line -> line.contains("Maximum Java Heap Size (in MB)") || line.contains("wrapper.java.maxmemory"));

				int appendIndex = lines.size();
				for (int i=0; i<lines.size(); i++) {
					if (lines.get(i).contains("wrapper.java.additional.50")) {
						appendIndex = i+1;
						break;
					}
				}
				lines.add(appendIndex, "set.default.max_memory_percent=50");
				lines.add(appendIndex, "");
				lines.add(appendIndex, "wrapper.java.additional.100=-XX:MaxRAMPercentage=%max_memory_percent%");
			}
			
			FileUtils.writeLines(wrapperConfFile, UTF_8.name(), lines);
			
			File hibernatePropsFile = new File(upgradeDir, "conf/hibernate.properties");
			String hibernateProps = FileUtils.readFileToString(hibernatePropsFile, UTF_8);
			hibernateProps = migrateHibernateDialects(hibernateProps);
			hibernateProps = migrateMySQLDriver(hibernateProps);
			hibernateProps = Strings.CS.replace(hibernateProps, "hibernate.hikari.autoCommit=false", 
					"hibernate.hikari.autoCommit=true");
			hibernateProps = Strings.CS.replace(hibernateProps, "javax.persistence.validation.mode",
					"jakarta.persistence.validation.mode");
			hibernateProps = Strings.CS.replace(hibernateProps, "GitPlex", "OneDev");
			hibernateProps = Strings.CS.replace(hibernateProps, "TurboDev", "OneDev");
			// Query plan caching is disabled in code, so these settings are obsolete.
			hibernateProps = hibernateProps.replaceAll(
					"(?m)^[ \\t]*hibernate\\.query\\.(?:plan_cache_enabled|plan_cache_max_size|plan_parameter_metadata_max_size)"
							+ "(?:[ \\t:=][^\\r\\n]*)?(?:\\r\\n|[\\r\\n]|$)", "");

			if (!hibernateProps.contains("hsqldb.lob_file_scale")) {
				hibernateProps = Strings.CS.replace(hibernateProps, "internaldb/onedev;", 
						"internaldb/onedev;hsqldb.lob_file_scale=4;");
			}
			if (!hibernateProps.contains("hsqldb.lob_compressed")) {
				hibernateProps = Strings.CS.replace(hibernateProps, "internaldb/onedev;",
						"internaldb/onedev;hsqldb.lob_compressed=true;");
			}
			if (!hibernateProps.contains("hsqldb.tx")) {
				hibernateProps = Strings.CS.replace(hibernateProps, "internaldb/onedev;",
						"internaldb/onedev;hsqldb.tx=mvcc;");
			}
			
			if (!hibernateProps.contains("hibernate.connection.autocommit=true")) {
				hibernateProps = Strings.CS.replace(hibernateProps, 
						"hibernate.connection.provider_class=org.hibernate.hikaricp.internal.HikariCPConnectionProvider", 
						"hibernate.connection.provider_class=org.hibernate.hikaricp.internal.HikariCPConnectionProvider\r\n"
						+ "hibernate.connection.autocommit=true");
			}
			
			hibernateProps = Strings.CS.replace(hibernateProps, "hibernate.connection.autocommit=true", "");
			hibernateProps = Strings.CS.replace(hibernateProps, "hibernate.hikari.leakDetectionThreshold=1800000", "");
			hibernateProps = Strings.CS.replace(hibernateProps, "org.hibernate.cache.ehcache.EhCacheRegionFactory", 
					"com.hazelcast.hibernate.HazelcastLocalCacheRegionFactory");
			hibernateProps = Strings.CS.replace(hibernateProps, "org.hibernate.cache.jcache.JCacheRegionFactory", 
					"com.hazelcast.hibernate.HazelcastLocalCacheRegionFactory");
			hibernateProps = Strings.CS.replace(hibernateProps, "com.hazelcast.hibernate.HazelcastLocalCacheRegionFactory",
					"io.onedev.server.persistence.HazelcastLocalCacheRegionFactory");
			if (!hibernateProps.contains("hibernate.cache.auto_evict_collection_cache=true")) {
				hibernateProps += "hibernate.cache.auto_evict_collection_cache=true\r\n";
				hibernateProps += "hibernate.javax.cache.provider=org.ehcache.jsr107.EhcacheCachingProvider\r\n"; 
				hibernateProps += "hibernate.javax.cache.missing_cache_strategy=create\r\n";
			}
			hibernateProps = Strings.CS.replace(hibernateProps, 
					"hibernate.javax.cache.provider=org.ehcache.jsr107.EhcacheCachingProvider", 
					"");
			hibernateProps = Strings.CS.replace(hibernateProps, 
					"hibernate.javax.cache.missing_cache_strategy=create", 
					"");
			
			hibernateProps = hibernateProps.replaceAll("\r\n(\r\n)+\r\n", "\r\n\r\n");
			
			writeStringToFile(hibernatePropsFile, hibernateProps, UTF_8);
			
			File serverPropsFile = new File(upgradeDir, "conf/server.properties");
			String serverProps = FileUtils.readFileToString(serverPropsFile, UTF_8);
			if (serverProps.contains("sessionTimeout")) 
				FileUtils.copyFile(new File(Bootstrap.getConfDir(), "server.properties"), serverPropsFile);
			serverProps = FileUtils.readFileToString(serverPropsFile, UTF_8);
			if (!serverProps.contains("ssh_port")) {
				serverProps += String.format("%n%nssh_port: 6611%n");
				writeStringToFile(serverPropsFile, serverProps, UTF_8);
			}
			
			File sampleKeystoreFile = new File(upgradeDir, "conf/sample.keystore");
			if (sampleKeystoreFile.exists())
				FileUtils.deletePath(sampleKeystoreFile);
			
			var logbackConfigFile = new File(upgradeDir, "conf/logback.xml");
			var logbackConfig = FileUtils.readFileToString(logbackConfigFile, UTF_8);
			logbackConfig = Strings.CS.replace(logbackConfig, 
					"<triggeringPolicy class=\"ch.qos.logback.core.rolling.SizeBasedTriggeringPolicy\"/>", 
					"<triggeringPolicy class=\"ch.qos.logback.core.rolling.SizeBasedTriggeringPolicy\"><maxFileSize>1MB</maxFileSize></triggeringPolicy>");
			logbackConfig = Strings.CS.replace(logbackConfig, "gitplex", "turbodev");
			logbackConfig = Strings.CS.replace(logbackConfig, "com.turbodev", "io.onedev");
			logbackConfig = Strings.CS.replace(logbackConfig, "turbodev", "onedev");
			
			if (!logbackConfig.contains("MaskingPatternLayout")) {
				logbackConfig = Strings.CS.replace(logbackConfig, 
						"ch.qos.logback.classic.encoder.PatternLayoutEncoder",
						"ch.qos.logback.core.encoder.LayoutWrappingEncoder");
				logbackConfig = Strings.CS.replace(logbackConfig, 
						"<pattern>", 
						"<layout class=\"io.onedev.commons.bootstrap.MaskingPatternLayout\">\n				<pattern>");
				logbackConfig = Strings.CS.replace(logbackConfig, 
						"</pattern>", 
						"</pattern>\n			</layout>");
			}
			if (!logbackConfig.contains("<charset>UTF-8</charset>")) {
				logbackConfig = logbackConfig.replaceFirst(
						"<file>\\$\\{logback\\.logFile\\}</file>\\s*<encoder class=\"ch\\.qos\\.logback\\.core\\.encoder\\.LayoutWrappingEncoder\">",
						Matcher.quoteReplacement("<file>${logback.logFile}</file>\n\t\t<encoder class=\"ch.qos.logback.core.encoder.LayoutWrappingEncoder\">\n\t\t\t<charset>UTF-8</charset>"));
			}
			
			if (!logbackConfig.contains("io.onedev.server.persistence.HazelcastLocalCacheRegionFactory")) {
				logbackConfig = Strings.CS.replace(logbackConfig, "<logger name=\"com.hazelcast\" level=\"ERROR\"/>",
						"<logger name=\"com.hazelcast\" level=\"ERROR\"/>\n\t<logger name=\"io.onedev.server.persistence.HazelcastLocalCacheRegionFactory\" level=\"WARN\"/>");
			}

			if (!logbackConfig.contains("org.hibernate.orm.deprecation")) {
				logbackConfig = Strings.CS.replace(logbackConfig, "</configuration>",
						"\t<logger name=\"org.hibernate.orm.deprecation\" level=\"ERROR\"/>\n</configuration>");
			}

			writeStringToFile(logbackConfigFile, logbackConfig, UTF_8);
			
			FileUtils.copyFile(new File(Bootstrap.installDir, "readme.txt"), new File(upgradeDir, "readme.txt"));
			FileUtils.copyFile(new File(Bootstrap.installDir, "license.txt"), new File(upgradeDir, "license.txt"));
			FileUtils.copyFile(new File(Bootstrap.installDir, RELEASE_PROPS_FILE), new File(upgradeDir, RELEASE_PROPS_FILE));

			FileUtils.createDir(new File(Bootstrap.installDir, INCOMPATIBILITIES_FILE).getParentFile());
			if (new File(upgradeDir, INCOMPATIBILITIES_SINCE_UPGRADED_VERSION_FILE).exists())
				FileUtils.deletePath(new File(upgradeDir, INCOMPATIBILITIES_SINCE_UPGRADED_VERSION_FILE));
			if (new File(upgradeDir, CHECKED_INCOMPATIBILITIES_SINCE_UPGRADED_VERSION_FILE).exists())
				FileUtils.deletePath(new File(upgradeDir, CHECKED_INCOMPATIBILITIES_SINCE_UPGRADED_VERSION_FILE));
			List<String> incompatibilities = FileUtils.readLines(
					new File(Bootstrap.installDir, INCOMPATIBILITIES_FILE), UTF_8);
			if (new File(upgradeDir, INCOMPATIBILITIES_FILE).exists()) {
				String lastIncompatibilityVersion = null;
				for (var line: FileUtils.readLines(new File(upgradeDir, INCOMPATIBILITIES_FILE), UTF_8)) {
					if (line.trim().startsWith("# ")) {
						lastIncompatibilityVersion = line.trim().substring(1).trim();
						break;
					}
				}
				
				if (lastIncompatibilityVersion != null) {
					var incompatibilitiesSinceUpgradedVersion = new ArrayList<>();
					for (var line: incompatibilities) {
						if (line.trim().startsWith("# ") 
								&& line.trim().substring(1).trim().equals(lastIncompatibilityVersion)) {
							break;
						} else {
							incompatibilitiesSinceUpgradedVersion.add(line);
						}
					}
					if (!incompatibilitiesSinceUpgradedVersion.isEmpty()) {
						FileUtils.writeFile(
								new File(upgradeDir, INCOMPATIBILITIES_SINCE_UPGRADED_VERSION_FILE), 
								Joiner.on("\n").join(incompatibilitiesSinceUpgradedVersion));
					}
				}
			}
			
			FileUtils.copyDirectory(
					new File(Bootstrap.installDir, INCOMPATIBILITIES_DIR), 
					new File(upgradeDir, INCOMPATIBILITIES_DIR));
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
		restoreExecutables(upgradeDir);
	}
	
	static String migrateHibernateDialects(String hibernateProps) throws IOException {
		var properties = new Properties();
		properties.load(new StringReader(hibernateProps));
		var dialectMatcher = Pattern.compile("(?m)^(\\h*([#!]\\h*)?hibernate\\.dialect\\h*[=:]\\h*)"
				+ "org\\.hibernate\\.dialect\\.MySQL5InnoDBDialect(?=\\h*$)").matcher(hibernateProps);
		var migrated = new StringBuilder();
		while (dialectMatcher.find()) {
			var connectionProperties = properties;
			if (dialectMatcher.group(2) != null) {
				// Commented examples have their own connection settings, separated by blank lines.
				var example = hibernateProps.substring(dialectMatcher.start()).split("\\r?\\n[ \\t]*\\r?\\n", 2)[0];
				connectionProperties = new Properties();
				var urlMatcher = Pattern.compile("(?m)^\\h*[#!]\\h*((?:hibernate\\.connection|jakarta\\.persistence\\.jdbc)"
						+ "\\.url\\h*[=:][^\\r\\n]*)$").matcher(example);
				while (urlMatcher.find())
					connectionProperties.load(new StringReader(urlMatcher.group(1)));
			}
			// Persist the file's configuration, independently of environment overrides.
			var url = connectionProperties.getProperty(JAKARTA_JDBC_URL,
					connectionProperties.getProperty("hibernate.connection.url", ""));
			var dialect = url.startsWith("jdbc:mariadb:")
					? "org.hibernate.dialect.MariaDBDialect" : "org.hibernate.dialect.MySQLDialect";
			dialectMatcher.appendReplacement(migrated, Matcher.quoteReplacement(dialectMatcher.group(1) + dialect));
		}
		return dialectMatcher.appendTail(migrated).toString();
	}

	static String migrateMySQLDriver(String hibernateProps) {
		// Update active settings and commented examples without persisting environment overrides.
		hibernateProps = hibernateProps.replaceAll(
				"(?m)^(\\h*[#!]?\\h*(?:hibernate\\.connection\\.driver_class|jakarta\\.persistence\\.jdbc\\.driver)"
						+ "\\h*[=:]\\h*)com\\.mysql\\.(?:cj\\.)?jdbc\\.Driver(?=\\h*$)", "$1" + HibernateConfig.MARIADB_DRIVER);
		return Pattern.compile("(?m)^(\\h*[#!]?\\h*(?:hibernate\\.connection|jakarta\\.persistence\\.jdbc)"
				+ "\\.url\\h*[=:]\\h*)(jdbc:mysql:.*?)(?=\\h*$)").matcher(hibernateProps)
				.replaceAll(match -> Matcher.quoteReplacement(match.group(1) + HibernateConfig.migrateMySQLUrl(match.group(2))));
	}

	static String migrateWrapperConf(String wrapperConf) {
		var mainClassPattern = Pattern.compile(
				"(?m)^(\\h*wrapper\\.java\\.mainclass\\h*=\\h*)([\\w.]+\\.WrapperSimpleApp)(\\h*(?:#.*)?)$");
		var mainClassMatcher = mainClassPattern.matcher(wrapperConf);
		String mainClass = null;
		while (mainClassMatcher.find())
			mainClass = mainClassMatcher.group(2);
		if (mainClass != null && !mainClass.equals("io.onedev.wrapper.WrapperSimpleApp")
				&& !Pattern.compile("(?m)^\\h*wrapper\\.launchd\\.label\\h*=").matcher(wrapperConf).find()) {
			// JSW installations (16.8.8 and earlier) keep their existing launchd plist.
			// Detect the old bridge before replacing it so subsequent upgrades are idempotent.
			var nameMatcher = Pattern.compile("(?m)^\\h*wrapper\\.name\\h*=([^\\r\\n#]*)").matcher(wrapperConf);
			String name = null;
			while (nameMatcher.find())
				name = nameMatcher.group(1).trim();
			if (name != null && !name.isEmpty())
				wrapperConf += lineSeparator() + "wrapper.launchd.label=org.tanukisoftware.wrapper." + name;
		}
		return mainClassPattern.matcher(wrapperConf).replaceAll("$1io.onedev.wrapper.WrapperSimpleApp$3");
	}

	protected void cleanAndCopy(File srcDir, File destDir) {
		try {
			FileUtils.cleanDir(destDir);
			FileUtils.copyDirectory(srcDir, destDir);
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}
	
	private void restoreExecutables(File installDir) {
		for (File file: new File(installDir, "bin").listFiles()) {
			if (file.getName().endsWith(".sh"))
				file.setExecutable(true);
		}
		for (File file: new File(installDir, "boot").listFiles()) {
			if (file.getName().startsWith("wrapper-"))
				file.setExecutable(true);
		}
	}

	@Override
	public void stop() {
	}
	
	static class DataVersion {
		int app = -1;
		
		int db = -1;
	}
}
