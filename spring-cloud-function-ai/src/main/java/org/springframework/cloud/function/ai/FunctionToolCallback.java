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

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.DefaultToolCallResultConverter;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.cloud.function.context.catalog.SimpleFunctionRegistry.FunctionInvocationWrapper;
import org.springframework.cloud.function.json.JsonMapper;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.util.Assert;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;

/**
 * {@link ToolCallback} that invokes a catalog function through its {@link FunctionInvocationWrapper},
 * so input and output conversion, composition and around-wrappers are the same as on the HTTP and
 * Stream paths.
 *
 * @author Oleksii Fenin
 * @since 5.1.2
 */
public class FunctionToolCallback implements ToolCallback {

	/**
	 * Property that carries the input of a function whose input is not a JSON object,
	 * since tool input is always a JSON object.
	 */
	public static final String INPUT_PROPERTY = "input";

	private final FunctionInvocationWrapper function;

	private final ToolDefinition toolDefinition;

	private final ToolMetadata toolMetadata;

	private final boolean inputWrapped;

	private final boolean textInput;

	private final JsonMapper jsonMapper;

	/**
	 * Create the callback.
	 * @param function the function to invoke, looked up with {@code application/json} as the output type
	 * @param toolDefinition the definition the model sees
	 * @param toolMetadata the metadata of the tool
	 * @param inputWrapped whether the function input is passed as the {@link #INPUT_PROPERTY} property
	 * @param textInput whether the function takes text, so a string input is passed as {@code text/plain}
	 * @param jsonMapper the mapper used to read and write the input
	 */
	public FunctionToolCallback(FunctionInvocationWrapper function, ToolDefinition toolDefinition,
			ToolMetadata toolMetadata, boolean inputWrapped, boolean textInput, JsonMapper jsonMapper) {
		this.function = function;
		this.toolDefinition = toolDefinition;
		this.toolMetadata = toolMetadata;
		this.inputWrapped = inputWrapped;
		this.textInput = textInput;
		this.jsonMapper = jsonMapper;
	}

	@Override
	public ToolDefinition getToolDefinition() {
		return this.toolDefinition;
	}

	@Override
	public ToolMetadata getToolMetadata() {
		return this.toolMetadata;
	}

	@Override
	public String call(String toolInput) {
		try {
			Object result = this.function.isSupplier() ? this.function.get() : this.function.apply(toInputMessage(toolInput));
			return toToolResult(result);
		}
		catch (RuntimeException ex) {
			throw new ToolExecutionException(this.toolDefinition, ex);
		}
	}

	// Only the content type is set: nothing the model sends can become a message header.
	private Message<byte[]> toInputMessage(String toolInput) {
		Object input = null;
		if (this.inputWrapped) {
			Map<?, ?> arguments = this.jsonMapper.fromJson(toolInput, Map.class);
			input = (arguments != null) ? arguments.get(INPUT_PROPERTY) : null;
			Assert.notNull(input, () -> "Tool input must have the '" + INPUT_PROPERTY + "' property");
		}
		if (!this.inputWrapped) {
			return message(toolInput, MimeTypeUtils.APPLICATION_JSON);
		}
		if (this.textInput && input instanceof String text) {
			return message(text, MimeTypeUtils.TEXT_PLAIN);
		}

		return message(this.jsonMapper.toString(input), MimeTypeUtils.APPLICATION_JSON);
	}

	private static Message<byte[]> message(String payload, MimeType contentType) {
		return MessageBuilder.withPayload(payload.getBytes(StandardCharsets.UTF_8))
			.setHeader(MessageHeaders.CONTENT_TYPE, contentType)
			.build();
	}

	private String toToolResult(Object result) {
		Object value = result instanceof Message<?> message ? message.getPayload() : result;
		if (value instanceof byte[] payload) {
			return new String(payload, StandardCharsets.UTF_8);
		}

		return new DefaultToolCallResultConverter().convert(value, this.function.isConsumer() ? void.class : null);
	}

}
