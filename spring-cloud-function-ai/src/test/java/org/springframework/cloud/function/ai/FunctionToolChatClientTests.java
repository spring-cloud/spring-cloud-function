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

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.function.context.config.ContextFunctionCatalogAutoConfiguration;
import org.springframework.cloud.function.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Calls a composed catalog function as a {@link ChatClient} tool through Spring AI's own tool calling loop.
 *
 * @author Oleksii Fenin
 */
public class FunctionToolChatClientTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(ContextFunctionCatalogAutoConfiguration.class,
				JacksonAutoConfiguration.class, FunctionAiAutoConfiguration.class))
		.withUserConfiguration(FunctionCatalogToolCallbackProviderTests.SampleFunctions.class)
		.withPropertyValues("spring.cloud.function.ai.tools.findOrder.definition=lookupOrder|enrich",
				"spring.cloud.function.ai.tools.findOrder.description=Finds an order by its id");

	@Test
	public void modelCallsComposedFunctionAsTool() {
		this.runner.run(context -> {
			ScriptedChatModel chatModel = new ScriptedChatModel();
			String answer = ChatClient.builder(chatModel)
				.defaultAdvisors(ToolCallingAdvisor.builder().build())
				.defaultToolCallbacks(context.getBean(ToolCallbackProvider.class))
				.build()
				.prompt()
				.user("Where is order 42?")
				.call()
				.content();

			assertThat(context.getBean(JsonMapper.class).<Map<String, Object>>fromJson(answer, Map.class))
				.isEqualTo(Map.of("orderId", "42", "status", "ENRICHED"));
			ToolCallingChatOptions options = (ToolCallingChatOptions) chatModel.prompts.get(0).getOptions();
			assertThat(options.getToolCallbacks()).extracting(ToolCallback::getToolDefinition)
				.singleElement()
				.satisfies(tool -> {
					assertThat(tool.name()).isEqualTo("findOrder");
					assertThat(tool.description()).isEqualTo("Finds an order by its id");
				});
		});
	}

	/**
	 * Asks for the tool on the first call and answers with the tool result on the second.
	 */
	static class ScriptedChatModel implements ChatModel {

		final List<Prompt> prompts = new CopyOnWriteArrayList<>();

		@Override
		public ChatOptions getOptions() {
			return ToolCallingChatOptions.builder().build();
		}

		@Override
		public ChatResponse call(Prompt prompt) {
			this.prompts.add(prompt);
			List<Message> instructions = prompt.getInstructions();
			if (instructions.get(instructions.size() - 1) instanceof ToolResponseMessage toolResponse) {
				return response(new AssistantMessage(toolResponse.getResponses().get(0).responseData()));
			}
			return response(AssistantMessage.builder()
				.content("")
				.toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "findOrder", "{\"orderId\":\"42\"}")))
				.build());
		}

		private static ChatResponse response(AssistantMessage message) {
			return new ChatResponse(List.of(new Generation(message)));
		}

	}

}
