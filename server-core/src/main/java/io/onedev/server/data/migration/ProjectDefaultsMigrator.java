package io.onedev.server.data.migration;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import org.dom4j.Element;
import org.dom4j.Node;

final class ProjectDefaultsMigrator {

	private ProjectDefaultsMigrator() {
	}

	static void migrate(File dataDir) {
		var files = Objects.requireNonNull(dataDir.listFiles());
		var projectFiles = Arrays.stream(files).filter(it -> it.getName().startsWith("Projects.xml")).toList();
		Element defaults = null;
		for (var file : projectFiles) {
			var dom = VersionedXmlDoc.fromFile(file);
			defaults = (Element) dom.selectSingleNode("/list/*[id='-1']");
			if (defaults != null)
				break;
		}
		if (defaults == null)
			return;

		migrateJobSecrets(dataDir, files, defaults.element("buildSetting").element("jobSecrets"));

		var rootProjectIds = new ArrayList<String>();
		for (var file : projectFiles) {
			var dom = VersionedXmlDoc.fromFile(file);
			boolean changed = false;
			for (var project : dom.getRootElement().elements()) {
				var projectId = project.elementTextTrim("id");
				if ("-1".equals(projectId)) {
					project.detach();
					changed = true;
				} else if (project.element("parent") == null) {
					rootProjectIds.add(projectId);
					mergeProjectDefaults(project, defaults);
					changed = true;
				}
			}
			if (changed)
				dom.writeToFile(file, false);
		}

		var lastActivityDateId = defaults.elementTextTrim("lastActivityDate");
		for (var file : files) {
			String xpath;
			if (file.getName().startsWith("ProjectLastActivityDates.xml")) {
				xpath = "/list/*[id='" + lastActivityDateId + "']";
			} else if (file.getName().startsWith("ProjectNumberCounters.xml")) {
				xpath = "/list/*[project='-1']";
			} else {
				continue;
			}
			var dom = VersionedXmlDoc.fromFile(file);
			var rows = dom.selectNodes(xpath);
			if (!rows.isEmpty()) {
				rows.forEach(Node::detach);
				dom.writeToFile(file, false);
			}
		}

		var authorizationKeys = Map.of(
				"BaseAuthorization", List.of("role"),
				"UserAuthorization", List.of("user", "role"),
				"GroupAuthorization", List.of("group", "role"),
				"AccessTokenAuthorization", List.of("token", "role"));
		for (var entry : authorizationKeys.entrySet())
			migrateRootProjectAuthorizations(files, rootProjectIds, entry.getKey(), entry.getValue());
	}

	private static void migrateJobSecrets(File dataDir, File[] files, Element jobSecrets) {
		if (jobSecrets.elements().isEmpty())
			return;

		var settingsFile = new File(dataDir, "Settings.xml");
		var settings = VersionedXmlDoc.fromFile(settingsFile);
		// A previous attempt may have saved the setting before removing the defaults project.
		if (settings.selectSingleNode("/list/*[key='JOB_SECRETS']") != null)
			return;

		var setting = settings.getRootElement().addElement("io.onedev.server.model.Setting");
		setting.addAttribute("revision", "0.0");
		updateIdCounter(files, "Setting", counter -> {
			var id = Long.toString(Math.incrementExact(Long.parseLong(counter.getTextTrim())));
			setting.addElement("id").setText(id);
			counter.setText(id);
		});
		setting.addElement("key").setText("JOB_SECRETS");
		var value = jobSecrets.createCopy("value");
		value.addAttribute("class", "list");
		setting.add(value);
		settings.writeToFile(settingsFile, false);
	}

	private static void mergeProjectDefaults(Element project, Element defaults) {
		appendProjectDefaultEntries(project, defaults, "branchProtections");
		appendProjectDefaultEntries(project, defaults, "tagProtections");
		appendProjectDefaultEntries(project, defaults, "webHooks");
		appendMissingProjectDefaultEntries(project.element("workspaceSpecs"), defaults.element("workspaceSpecs"), "name");

		var buildSetting = project.element("buildSetting");
		var buildDefaults = defaults.element("buildSetting");
		for (var property : List.of("buildPreservations", "defaultFixedIssueFilters"))
			appendProjectDefaultEntries(buildSetting, buildDefaults, property);
		appendMissingProjectDefaultEntries(buildSetting.element("jobProperties"), buildDefaults.element("jobProperties"), "name");
		inheritProjectDefault(buildSetting, buildDefaults, "cachePreserveDays");

		inheritProjectDefault(project.element("issueSetting"), defaults.element("issueSetting"), "branchPrefix");
		var pullRequestSetting = project.element("pullRequestSetting");
		var pullRequestDefaults = defaults.element("pullRequestSetting");
		inheritProjectDefault(pullRequestSetting, pullRequestDefaults, "defaultMergeStrategy");
		inheritProjectDefault(pullRequestSetting, pullRequestDefaults, "deleteSourceBranchAfterMerge");
		if (pullRequestSetting.element("defaultAssignees").elements().isEmpty())
			appendProjectDefaultEntries(pullRequestSetting, pullRequestDefaults, "defaultAssignees");

		var indexingSetting = project.element("codeIndexingSetting");
		var indexingDefaults = defaults.element("codeIndexingSetting");
		inheritProjectDefault(indexingSetting, indexingDefaults, "analysisFiles");
		inheritProjectDefault(indexingSetting, indexingDefaults, "requireLoginForAutoIndexing");
		inheritProjectDefault(project.element("aiSetting"), defaults.element("aiSetting"), "excludedReviewFiles");

		var defaultWikiFolder = (Element) defaults.selectSingleNode("wikiSetting/folder");
		if (defaultWikiFolder != null) {
			var wikiSetting = project.element("wikiSetting");
			if (wikiSetting == null)
				wikiSetting = project.addElement("wikiSetting");
			if (wikiSetting.element("folder") == null)
				wikiSetting.add(defaultWikiFolder.createCopy());
		}

		var contributedSettings = project.element("contributedSettings");
		var localSettings = new HashMap<String, Element>();
		for (var entry : contributedSettings.elements())
			localSettings.put(entry.elementText("string"), entry.elements().get(1));
		for (var entry : defaults.element("contributedSettings").elements()) {
			var localSetting = localSettings.get(entry.elementText("string"));
			if (localSetting == null) {
				contributedSettings.add(entry.createCopy());
			} else {
				var notifications = localSetting.element("notifications");
				if (notifications != null)
					appendMissingProjectDefaultEntries(notifications, entry.elements().get(1).element("notifications"), "webhookUrl");
			}
		}
	}

	private static void inheritProjectDefault(Element settings, Element defaults, String property) {
		var value = defaults.element(property);
		if (value != null && settings.element(property) == null)
			settings.add(value.createCopy());
	}

	private static void appendProjectDefaultEntries(Element settings, Element defaults, String property) {
		var entries = settings.element(property);
		for (var entry : defaults.element(property).elements())
			entries.add(entry.createCopy());
	}

	private static void appendMissingProjectDefaultEntries(Element entries, Element defaults, String key) {
		var existingKeys = new HashSet<String>();
		for (var entry : entries.elements())
			existingKeys.add(entry.elementText(key));
		for (var entry : defaults.elements()) {
			if (existingKeys.add(entry.elementText(key)))
				entries.add(entry.createCopy());
		}
	}

	private static void migrateRootProjectAuthorizations(File[] files, List<String> rootProjectIds,
			String entityType, List<String> keyProperties) {
		var existing = new HashMap<String, Set<List<String>>>();
		for (var projectId : rootProjectIds)
			existing.put(projectId, new HashSet<>());

		var filesWithDefaults = new ArrayList<File>();
		for (var file : files) {
			if (!file.getName().startsWith(entityType + "s.xml"))
				continue;
			var dom = VersionedXmlDoc.fromFile(file);
			boolean hasDefaults = false;
			for (var authorization : dom.getRootElement().elements()) {
				var projectId = authorization.elementTextTrim("project");
				if ("-1".equals(projectId)) {
					hasDefaults = true;
				} else if (existing.containsKey(projectId)) {
					existing.get(projectId).add(keyProperties.stream().map(authorization::elementTextTrim).toList());
				}
			}
			if (hasDefaults)
				filesWithDefaults.add(file);
		}
		if (!filesWithDefaults.isEmpty()) {
			updateIdCounter(files, entityType, counter ->
					copyRootProjectAuthorizations(filesWithDefaults, existing, keyProperties, counter));
		}
	}

	private static void updateIdCounter(File[] files, String entityType, Consumer<Element> update) {
		var counterPath = "/list/*[entityName='io.onedev.server.model." + entityType + "']/maxId";
		for (var file : files) {
			if (file.getName().startsWith("EntityIdCounters.xml")) {
				var counters = VersionedXmlDoc.fromFile(file);
				var counter = (Element) counters.selectSingleNode(counterPath);
				if (counter != null) {
					update.accept(counter);
					counters.writeToFile(file, false);
					return;
				}
			}
		}
		throw new IllegalStateException("Missing entity ID counter for " + entityType);
	}

	private static void copyRootProjectAuthorizations(List<File> files, Map<String, Set<List<String>>> existing,
			List<String> keyProperties, Element counter) {
		long maxId = Long.parseLong(counter.getTextTrim());

		for (var file : files) {
			var dom = VersionedXmlDoc.fromFile(file);
			var list = dom.getRootElement();
			var rows = dom.selectNodes("/list/*[project='-1']");
			for (var node : rows) {
				var authorization = (Element) node;
				authorization.detach();
				var key = keyProperties.stream().map(authorization::elementTextTrim).toList();
				for (var entry : existing.entrySet()) {
					if (entry.getValue().add(key)) {
						var copy = authorization.createCopy();
						maxId = Math.incrementExact(maxId);
						copy.element("id").setText(Long.toString(maxId));
						copy.element("project").setText(entry.getKey());
						list.add(copy);
					}
				}
			}
			dom.writeToFile(file, false);
		}
		counter.setText(Long.toString(maxId));
	}

}
