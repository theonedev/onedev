package io.onedev.server.util.xstream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import com.thoughtworks.xstream.XStream;
import com.thoughtworks.xstream.converters.ConversionException;

class RecordConverterTest {

	private record Entry(String name, int count, boolean active) {
		Entry {
			if (count < 0)
				throw new IllegalArgumentException();
		}
	}

	private record Pair(Entry first, Object second) {
	}

	private final XStream xstream = new XStream();

	RecordConverterTest() {
		xstream.registerConverter(new RecordConverter(xstream.getMapper(), xstream.getReflectionProvider()));
		xstream.allowTypes(new Class<?>[]{Entry.class, Pair.class});
		xstream.alias("entry", Entry.class);
		xstream.aliasField("label", Entry.class, "name");
	}

	@Test
	void roundTripsNestedRecordsWithDeclaredAndRuntimeTypes() {
		var pair = new Pair(new Entry(null, 1, true), new Entry("second", 2, false));
		assertEquals(pair, xstream.fromXML(xstream.toXML(pair)));
	}

	@Test
	void matchesComponentsByNameAndDefaultsMissingValues() {
		var xml = "<entry><active>true</active><label>example</label></entry>";
		assertEquals(new Entry("example", 0, true), xstream.fromXML(xml));
	}

	@Test
	void enforcesCanonicalConstructorValidation() {
		assertThrows(ConversionException.class, () -> xstream.fromXML("<entry><count>-1</count></entry>"));
	}

}
