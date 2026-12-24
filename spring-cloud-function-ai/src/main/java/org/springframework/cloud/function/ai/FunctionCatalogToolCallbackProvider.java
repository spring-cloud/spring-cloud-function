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

package org.springframework.cloud.function.ai;

import java.lang.reflect.Type;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.ai.util.json.schema.JsonSchemaGenerator;
import org.springframework.cloud.function.context.FunctionCatalog;
import org.springframework.cloud.function.context.catalog.FunctionTypeUtils;
import org.springframework.cloud.function.context.catalog.SimpleFunctionRegistry.FunctionInvocationWrapper;
import org.springframework.cloud.function.context.config.RoutingFunction;
import org.springframework.cloud.function.json.JsonMapper;
import org.springframework.util.MimeTypeUtils;
import org.springframework.util.StringUtils;

/**
 * {@link ToolCallbackProvider} that publishes the catalog functions listed under
 * {@code spring.cloud.function.ai.tools} as Spring AI tools. Spring AI's MCP server
 * auto-configuration picks up every {@link ToolCallbackProvider}, so the same functions
 * also become MCP server tools.
 * <p>
 * Every listed definition is validated when the provider is created, so a definition that cannot be
 * published fails the application start instead of the first tool call. Since the caller is a model,
 * only definitions that are listed explicitly are published, each function they name must be found
 * under that exact name, and the routing function is refused.
 *
 * @author Oleksii Fenin
 * @since 5.1.2
 */
public class FunctionCatalogToolCallbackProvider implements ToolCallbackProvider {

	private static final String EMPTY_OBJECT_SCHEMA = "{\"type\":\"object\",\"properties\":{}}";

	private final ToolCallback[] toolCallbacks;

	public FunctionCatalogToolCallbackProvider(FunctionCatalog functionCatalog, FunctionAiProperties properties,
			JsonMapper jsonMapper) {
		this.toolCallbacks = properties.getTools()
			.entrySet()
			.stream()
			.map(tool -> createToolCallback(functionCatalog, tool.getKey(), tool.getValue(), jsonMapper))
			.toArray(ToolCallback[]::new);
	}

	@Override
	public ToolCallback[] getToolCallbacks() {
		return this.toolCallbacks.clone();
	}

	private static ToolCallback createToolCallback(FunctionCatalog functionCatalog, String toolName,
			FunctionAiProperties.Tool tool, JsonMapper jsonMapper) {
		String definition = StringUtils.trimAllWhitespace(StringUtils.hasText(tool.getDefinition()) ? tool.getDefinition() : toolName);
		assertComponentsPublishable(functionCatalog, toolName, definition);
		FunctionInvocationWrapper function = functionCatalog.lookup(definition, MimeTypeUtils.APPLICATION_JSON_VALUE);
		if (function == null) {
			throw new IllegalStateException(failure(toolName, definition, "cannot be looked up in the FunctionCatalog"));
		}
		if (function.isInputTypePublisher() || function.isOutputTypePublisher()) {
			throw new IllegalStateException(failure(toolName, definition, "is reactive, which tools do not support"));
		}
		Type payloadType = function.isSupplier() ? null : payloadType(function);
		String inputSchema = function.isSupplier() ? EMPTY_OBJECT_SCHEMA : JsonSchemaGenerator.generateForType(payloadType);
		boolean inputWrapped = !isObjectSchema(inputSchema, jsonMapper);
		ToolDefinition toolDefinition = ToolDefinition.builder()
			.name(toolName)
			.description(StringUtils.hasText(tool.getDescription()) ? tool.getDescription()
					: "Invokes the '" + definition + "' function.")
			.inputSchema(inputWrapped ? wrapInputSchema(inputSchema, jsonMapper) : inputSchema)
			.build();
		ToolMetadata toolMetadata = ToolMetadata.builder().returnDirect(tool.isReturnDirect()).build();
		boolean textInput = payloadType == Object.class || (payloadType != null
				&& CharSequence.class.isAssignableFrom(FunctionTypeUtils.getRawType(payloadType)));

		return new FunctionToolCallback(function, toolDefinition, toolMetadata, inputWrapped, textInput, jsonMapper);
	}

	private static void assertComponentsPublishable(FunctionCatalog functionCatalog, String toolName, String definition) {
		if (definition.contains(",")) {
			throw new IllegalStateException(failure(toolName, definition,
					"has several inputs or outputs, which tools do not support"));
		}
		for (String name : StringUtils.tokenizeToStringArray(definition, "|")) {
			FunctionInvocationWrapper component = RoutingFunction.FUNCTION_NAME.equals(name) ? null
					: functionCatalog.lookup(name);
			// with a single function in the catalog, lookup falls back to it for any unknown name
			if (component != null && !name.equals(component.getFunctionDefinition())) {
				component = null;
			}
			if (component == null) {
				throw new IllegalStateException(failure(toolName, definition, "refers to '" + name
						+ "', which " + (RoutingFunction.FUNCTION_NAME.equals(name) ? "is the routing function"
								: "cannot be looked up in the FunctionCatalog")));
			}
			if (component.isRoutingFunction()) {
				throw new IllegalStateException(failure(toolName, definition, "refers to '" + name
						+ "', which is the routing function"));
			}
		}
	}

	// an untyped payload, such as Message<?>, resolves to no type
	private static Type payloadType(FunctionInvocationWrapper function) {
		Type payloadType = FunctionTypeUtils.getGenericType(function.getInputType());

		return (payloadType != null) ? payloadType : Object.class;
	}

	private static boolean isObjectSchema(String schema, JsonMapper jsonMapper) {
		Map<?, ?> parsedSchema = jsonMapper.fromJson(schema, Map.class);
		return "object".equals(parsedSchema.get("type"));
	}

	private static String wrapInputSchema(String schema, JsonMapper jsonMapper) {
		Map<String, Object> inputSchema = new LinkedHashMap<>(jsonMapper.<Map<String, Object>>fromJson(schema, Map.class));
		Map<String, Object> wrapper = new LinkedHashMap<>();
		if (inputSchema.containsKey("$schema")) {
			wrapper.put("$schema", inputSchema.remove("$schema"));
		}
		wrapper.put("type", "object");
		wrapper.put("properties", Map.of(FunctionToolCallback.INPUT_PROPERTY, inputSchema));
		wrapper.put("required", List.of(FunctionToolCallback.INPUT_PROPERTY));
		wrapper.put("additionalProperties", false);
		return jsonMapper.toString(wrapper);
	}

	private static String failure(String toolName, String definition, String reason) {
		return "Tool '" + toolName + "' can not be published: function definition '" + definition + "' " + reason;
	}

}
