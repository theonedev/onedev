package io.onedev.server.data.migration;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.dom4j.Element;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ContributingBranchesMigrationTest {

	@TempDir
	Path directory;

	@Test
	void backfillsBuildsFromLinkedRequestAndPreservesThePreviewTarget() throws Exception {
		var selected = "a".repeat(40);
		var other = "b".repeat(40);
		Files.writeString(directory.resolve("PullRequests.xml"), """
				<list>
				  <request><id>1</id><submitter>8</submitter><autoMerge/>
				    <sourceBranch>feature</sourceBranch><targetBranch>main</targetBranch>
				    <buildCommitHash>%1$s</buildCommitHash>
				    <mergePreview><targetBranch>old-target</targetBranch><mergeCommitHash>%1$s</mergeCommitHash></mergePreview>
				  </request>
				</list>
				""".formatted(selected));
		Files.writeString(directory.resolve("PullRequests.xml.2"), """
				<list>
				  <request><id>2</id><submitter>9</submitter><autoMerge/>
				    <sourceBranch>fix</sourceBranch><targetBranch>release</targetBranch>
				    <buildCommitHash>%s</buildCommitHash>
				    <mergePreview><targetBranch>previous</targetBranch><mergeCommitHash>%s</mergeCommitHash></mergePreview>
				  </request>
				  <request><id>3</id><submitter>9</submitter><autoMerge/>
				    <sourceBranch>draft</sourceBranch><targetBranch>main</targetBranch>
				  </request>
				</list>
				""".formatted(selected, other));
		Files.writeString(directory.resolve("Builds.xml.2"), """
				<list>
				  <build><id>10</id><commitHash>%1$s</commitHash><request>1</request></build>
				  <build><id>11</id><commitHash>%2$s</commitHash><request>2</request></build>
				  <build><id>12</id><commitHash>%1$s</commitHash></build>
				</list>
				""".formatted(selected, other));

		assertTrue(MigrationHelper.migrate("260", new DataMigrator(), directory.toFile()));

		var matching = records("PullRequests.xml").get(0);
		assertEquals(List.of("feature", "old-target"), branches(matching.element("mergePreview"), "contributingBranches"));
		assertEquals(List.of("feature", "old-target"), branches(matching, "buildCommitContributingBranches"));
		var requests = records("PullRequests.xml.2");
		assertEquals(List.of("fix", "previous"), branches(requests.get(0).element("mergePreview"), "contributingBranches"));
		assertEquals(List.of("fix", "release"), branches(requests.get(0), "buildCommitContributingBranches"));
		assertNull(requests.get(1).element("buildCommitContributingBranches"));
		var builds = records("Builds.xml.2");
		assertEquals(List.of("feature", "main"), branches(builds.get(0), "contributingBranches"));
		assertEquals(List.of("fix", "release"), branches(builds.get(1), "contributingBranches"));
		assertNull(builds.get(2).element("contributingBranches"));
	}

	private List<Element> records(String name) {
		return VersionedXmlDoc.fromFile(directory.resolve(name).toFile()).getRootElement().elements();
	}

	private List<String> branches(Element record, String property) {
		return record.element(property).elements("string").stream().map(Element::getText).toList();
	}
}
