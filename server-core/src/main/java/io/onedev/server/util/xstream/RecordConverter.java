package io.onedev.server.util.xstream;

import java.util.HashMap;

import com.google.common.base.Defaults;
import com.thoughtworks.xstream.converters.ConversionException;
import com.thoughtworks.xstream.converters.UnmarshallingContext;
import com.thoughtworks.xstream.converters.reflection.ReflectionProvider;
import com.thoughtworks.xstream.core.util.HierarchicalStreams;
import com.thoughtworks.xstream.io.HierarchicalStreamReader;
import com.thoughtworks.xstream.mapper.Mapper;

/**
 * Backport of XStream's record support for 1.4.x. Keep the usual field mapping
 * on write, but restore records through their canonical constructor.
 */
public final class RecordConverter extends ReflectionConverter {

	public RecordConverter(Mapper mapper, ReflectionProvider reflectionProvider) {
		super(mapper, reflectionProvider);
	}

	@Override
	public boolean canConvert(@SuppressWarnings("rawtypes") Class type) {
		return type.isRecord();
	}

	@Override
	public Object unmarshal(HierarchicalStreamReader reader, UnmarshallingContext context) {
		Class<?> type = context.getRequiredType();
		var components = type.getRecordComponents();
		var positions = new HashMap<String, Integer>();
		var parameterTypes = new Class<?>[components.length];
		var arguments = new Object[components.length];
		for (int i = 0; i < components.length; i++) {
			positions.put(components[i].getName(), i);
			parameterTypes[i] = components[i].getType();
			arguments[i] = Defaults.defaultValue(parameterTypes[i]);
		}

		while (reader.hasMoreChildren()) {
			reader.moveDown();
			var name = mapper.realMember(type, reader.getNodeName());
			var position = positions.remove(name);
			if (position == null) {
				if (reflectionProvider.getFieldOrNull(type, name) != null)
					throw new DuplicateFieldException(name);
				if (!mapper.isIgnoredElement(name))
					throw new UnknownFieldException(type.getName(), name);
			} else if (mapper.shouldSerializeMember(type, name)) {
				var className = HierarchicalStreams.readClassAttribute(reader, mapper);
				var valueType = className != null ? mapper.realClass(className) : parameterTypes[position];
				arguments[position] = unmarshallField(context, null, valueType, reflectionProvider.getField(type, name));
			}
			reader.moveUp();
		}

		try {
			var constructor = type.getDeclaredConstructor(parameterTypes);
			constructor.setAccessible(true);
			return constructor.newInstance(arguments);
		} catch (ReflectiveOperationException | IllegalArgumentException e) {
			throw new ConversionException("Unable to construct record " + type.getName(), e);
		}
	}

}
