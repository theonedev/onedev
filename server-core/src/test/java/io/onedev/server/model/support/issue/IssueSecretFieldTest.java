package io.onedev.server.model.support.issue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.SerializationUtils;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.commons.loader.ImplementationRegistry;
import io.onedev.server.buildspecmodel.inputspec.Input;
import io.onedev.server.buildspecmodel.inputspec.InputSpec;
import io.onedev.server.buildspecmodel.inputspec.SecretInput;
import io.onedev.server.model.IssueChange;
import io.onedev.server.model.IssueField;
import io.onedev.server.model.support.issue.changedata.IssueBatchUpdateData;
import io.onedev.server.model.support.issue.changedata.IssueFieldChangeData;
import io.onedev.server.model.support.issue.changedata.IssueStateChangeData;
import io.onedev.server.util.jackson.ObjectMapperProvider;
import io.onedev.server.util.jackson.hibernate.HibernateObjectMapperConfigurator;
import io.onedev.server.util.jackson.hibernate.HibernateObjectMapperModule;

class IssueSecretFieldTest {

	private final ObjectMapper mapper = new ObjectMapperProvider(Set.of(), Set.of(), mock(ImplementationRegistry.class),
			Set.of(new HibernateObjectMapperConfigurator(new HibernateObjectMapperModule(null)))).get();

	private static Input password(String value) {
		return new Input("Password", InputSpec.SECRET, List.of(value));
	}

	@Test
	void masksCurrentValuesWithoutChangingTheIssue() {
		var field = new IssueField();
		field.setType(InputSpec.SECRET);
		field.setValue("private-value");
		var json = mapper.valueToTree(field);
		assertEquals(SecretInput.MASK, json.get("value").asText());
		assertFalse(json.toString().contains("private-value"));
		assertEquals("private-value", field.getValue());
		assertEquals(List.of(SecretInput.MASK), password("private-value").getMaskedValues());
		assertTrue(new Input("Password", InputSpec.SECRET, List.of()).getMaskedValues().isEmpty());

		field.setType(InputSpec.TEXT);
		assertEquals("private-value", mapper.valueToTree(field).get("value").asText());
		var labels = List.of("a", "b");
		assertEquals(labels, new Input("Labels", InputSpec.ENUMERATION, labels).getMaskedValues());
	}

	@Test
	void masksHistoryInJson() {
		var data = new IssueFieldChangeData(Map.of("Password", password("private-before")),
				Map.of("Password", password("private-after")));
		var change = new IssueChange();
		change.setData(data);
		var json = mapper.valueToTree(change);
		assertFalse(json.toString().contains("private-"));
		for (var side : List.of("oldFields", "newFields"))
			assertEquals(SecretInput.MASK, json.at("/data/" + side + "/Password/values/0").asText());
	}

	@Test
	void masksReplacementsWhenRenderingStoredHistory() {
		var before = password("private-before");
		var after = password("private-after");
		var oldFields = Map.of("Password", before);
		var newFields = Map.of("Password", after);
		for (var change : List.of(
				new IssueFieldChangeData(oldFields, newFields),
				new IssueStateChangeData("Open", "Closed", oldFields, newFields),
				new IssueBatchUpdateData("Open", "Open", false, false, List.of(), List.of(), oldFields, newFields))) {
			var data = SerializationUtils.clone(change);
			assertMaskedReplacement(data);
			assertEquals(oldFields, data.getOldFields());
			assertEquals(newFields, data.getNewFields());
		}
	}

	private static void assertMaskedReplacement(IssueFieldChangeData data) {
		var detail = data.getActivityDetail();
		for (var body : List.of(detail.getHtmlVersion(), detail.getTextVersion())) {
			assertTrue(body.contains("Password"));
			assertTrue(body.contains(SecretInput.MASK));
			assertFalse(body.contains("private-"));
		}
	}

	@Test
	void distinguishesAddingAndRemovingASecret() {
		var filled = Map.of("Password", password("private-value"));
		var empty = Map.of("Password", new Input("Password", InputSpec.SECRET, List.of()));
		var added = new IssueFieldChangeData(empty, filled).getActivityDetail().getTextVersion();
		var removed = new IssueFieldChangeData(filled, empty).getActivityDetail().getTextVersion();
		assertTrue(added.contains("Previous Value: <empty>\nCurrent Value: " + SecretInput.MASK));
		assertTrue(removed.contains("Previous Value: " + SecretInput.MASK + "\nCurrent Value: <empty>"));
	}

	@Test
	void skipsUnchangedSecretsWhenOtherFieldsChange() {
		var fields = Map.of("Password", password("private-value"));
		var data = new IssueStateChangeData("Open", "Closed", fields, fields);
		var text = data.getActivityDetail().getTextVersion();
		assertTrue(text.contains("Closed"));
		assertFalse(text.contains("Password"));
		assertFalse(text.contains(SecretInput.MASK));
	}
}
