/*
 * Copyright 2026-present the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.springframework.cloud.function.context.catalog;

import java.beans.PropertyDescriptor;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.math.BigInteger;
import java.net.URI;
import java.net.URL;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.temporal.Temporal;
import java.util.Collection;
import java.util.Date;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import org.springframework.beans.BeanUtils;
import org.springframework.core.ResolvableType;
import org.springframework.lang.Nullable;
import org.springframework.util.ClassUtils;

/**
 * Minimal, dependency-free generator of a JSON Schema (draft 2020-12) describing the
 * input of a function. It covers scalars, enums, arrays, collections, maps,
 * {@link Optional}, records and JavaBean-style POJOs. {@code Message}, {@code Flux} and
 * {@code Mono} wrappers are unwrapped. It intentionally does not interpret Jackson or
 * validation annotations; integrations that need a richer schema can set one explicitly
 * via {@code FunctionRegistration#inputSchema(String)}.
 *
 * @author Chetan Marisetty
 * @since 5.1.1
 */
public final class FunctionInputSchemaGenerator {

	/**
	 * JSON Schema dialect declared by the generated schemas.
	 */
	public static final String SCHEMA_DIALECT = "https://json-schema.org/draft/2020-12/schema";

	private static final Log logger = LogFactory.getLog(FunctionInputSchemaGenerator.class);

	private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

	private static final int MAX_UNWRAP_DEPTH = 4;

	private FunctionInputSchemaGenerator() {
	}

	/**
	 * Generate the JSON Schema of the input of the provided function type.
	 * @param functionType the type of a Function or Consumer (Supplier yields null)
	 * @return the schema as a JSON string, or null if the function has no input, the input
	 * type is unknown ({@code Object}) or the schema could not be derived
	 */
	@Nullable
	public static String generateInputSchema(@Nullable Type functionType) {
		if (functionType == null) {
			return null;
		}
		try {
			Type inputType = FunctionTypeUtils.getInputType(functionType);
			for (int i = 0; inputType != null && i < MAX_UNWRAP_DEPTH
					&& (FunctionTypeUtils.isPublisher(inputType) || FunctionTypeUtils.isMessage(inputType)); i++) {
				inputType = FunctionTypeUtils.getGenericType(inputType);
			}
			if (inputType == null) {
				return null;
			}
			ResolvableType resolvableInputType = ResolvableType.forType(inputType);
			Class<?> rawInputType = resolvableInputType.resolve(Object.class);
			if (rawInputType == Object.class || rawInputType == Void.class || rawInputType == void.class) {
				return null;
			}
			ObjectNode schema = NODES.objectNode();
			schema.put("$schema", SCHEMA_DIALECT);
			schema.setAll(schemaFor(resolvableInputType, new HashSet<>()));
			return schema.toString();
		}
		catch (Exception ex) {
			if (logger.isDebugEnabled()) {
				logger.debug("Failed to derive input schema for function type " + functionType, ex);
			}
			return null;
		}
	}

	private static ObjectNode schemaFor(ResolvableType type, Set<Class<?>> visiting) {
		ObjectNode schema = NODES.objectNode();
		Class<?> rawType = type.resolve(Object.class);
		if (rawType == Optional.class) {
			return schemaFor(type.getGeneric(0), visiting);
		}
		if (rawType == byte[].class) {
			schema.put("type", "string");
			schema.put("contentEncoding", "base64");
			return schema;
		}
		Class<?> clazz = ClassUtils.resolvePrimitiveIfNecessary(rawType);
		if (CharSequence.class.isAssignableFrom(clazz) || clazz == Character.class) {
			schema.put("type", "string");
		}
		else if (clazz == Boolean.class) {
			schema.put("type", "boolean");
		}
		else if (clazz == Byte.class || clazz == Short.class || clazz == Integer.class
				|| clazz == Long.class || clazz == BigInteger.class) {
			schema.put("type", "integer");
		}
		else if (Number.class.isAssignableFrom(clazz)) {
			schema.put("type", "number");
		}
		else if (clazz.isEnum()) {
			schema.put("type", "string");
			ArrayNode values = schema.putArray("enum");
			for (Object constant : clazz.getEnumConstants()) {
				values.add(((Enum<?>) constant).name());
			}
		}
		else if (clazz == UUID.class) {
			schema.put("type", "string");
			schema.put("format", "uuid");
		}
		else if (clazz == URI.class || clazz == URL.class) {
			schema.put("type", "string");
			schema.put("format", "uri");
		}
		else if (clazz == LocalDate.class) {
			schema.put("type", "string");
			schema.put("format", "date");
		}
		else if (clazz == Instant.class || clazz == OffsetDateTime.class || clazz == ZonedDateTime.class
				|| clazz == Date.class) {
			schema.put("type", "string");
			schema.put("format", "date-time");
		}
		else if (Temporal.class.isAssignableFrom(clazz)) {
			schema.put("type", "string");
		}
		else if (clazz.isArray()) {
			schema.put("type", "array");
			schema.set("items", schemaFor(type.getComponentType(), visiting));
		}
		else if (Collection.class.isAssignableFrom(clazz)) {
			schema.put("type", "array");
			schema.set("items", schemaFor(type.asCollection().getGeneric(0), visiting));
		}
		else if (Map.class.isAssignableFrom(clazz)) {
			schema.put("type", "object");
			schema.set("additionalProperties", schemaFor(type.asMap().getGeneric(1), visiting));
		}
		else if (clazz == Object.class || isOpaqueType(clazz) || visiting.contains(clazz)) {
			// unknown, infrastructure or recursive type: an empty schema accepts any value
		}
		else {
			visiting.add(clazz);
			try {
				schema.put("type", "object");
				describeProperties(type, clazz, schema, visiting);
			}
			finally {
				visiting.remove(clazz);
			}
		}
		return schema;
	}

	private static void describeProperties(ResolvableType type, Class<?> clazz, ObjectNode schema,
			Set<Class<?>> visiting) {
		ObjectNode properties = schema.putObject("properties");
		if (clazz.isRecord()) {
			ArrayNode required = NODES.arrayNode();
			for (RecordComponent component : clazz.getRecordComponents()) {
				properties.set(component.getName(),
						schemaFor(ResolvableType.forType(component.getGenericType(), type), visiting));
				required.add(component.getName());
			}
			if (!required.isEmpty()) {
				schema.set("required", required);
			}
			return;
		}
		for (PropertyDescriptor descriptor : BeanUtils.getPropertyDescriptors(clazz)) {
			Method readMethod = descriptor.getReadMethod();
			Method writeMethod = descriptor.getWriteMethod();
			if ("class".equals(descriptor.getName()) || (readMethod == null && writeMethod == null)) {
				continue;
			}
			Type propertyType = (readMethod != null)
					? readMethod.getGenericReturnType()
					: writeMethod.getGenericParameterTypes()[0];
			properties.set(descriptor.getName(), schemaFor(ResolvableType.forType(propertyType, type), visiting));
		}
	}

	private static boolean isOpaqueType(Class<?> clazz) {
		String name = clazz.getName();
		return name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("tools.jackson.")
				|| name.startsWith("com.fasterxml.jackson.") || name.startsWith("reactor.")
				|| name.startsWith("org.reactivestreams.");
	}

}
