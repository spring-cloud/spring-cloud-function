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
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.function.context.catalog.FunctionAroundWrapper;
import org.springframework.cloud.function.context.catalog.SimpleFunctionRegistry.FunctionInvocationWrapper;
import org.springframework.cloud.function.context.config.ContextFunctionCatalogAutoConfiguration;
import org.springframework.cloud.function.json.JsonMapper;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * @author Oleksii Fenin
 */
public class FunctionCatalogToolCallbackProviderTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(ContextFunctionCatalogAutoConfiguration.class,
				JacksonAutoConfiguration.class, FunctionAiAutoConfiguration.class))
		.withUserConfiguration(SampleFunctions.class);

	@Test
	public void publishesNothingWithoutTools() {
		this.runner.run(context -> assertThat(context).doesNotHaveBean(ToolCallbackProvider.class));
	}

	@Test
	public void wrapsInputThatIsNotAnObject() {
		this.runner.withPropertyValues("spring.cloud.function.ai.tools.uppercase.description=Upper-cases text")
			.run(context -> {
				ToolCallback tool = tool(context.getBean(ToolCallbackProvider.class), "uppercase");
				Map<?, ?> schema = context.getBean(JsonMapper.class).fromJson(tool.getToolDefinition().inputSchema(), Map.class);
				assertThat(schema.get("type")).isEqualTo("object");
				assertThat(schema.get("required")).isEqualTo(List.of("input"));
				assertThat(schema.get("properties")).isEqualTo(Map.of("input", Map.of("type", "string")));
				assertThat(tool.getToolDefinition().description()).isEqualTo("Upper-cases text");
				assertThat(tool.call("{\"input\":\"hello\"}")).isEqualTo("\"HELLO\"");
			});
	}

	@Test
	public void invokesComposedFunctionUnderToolName() {
		this.runner.withPropertyValues("spring.cloud.function.ai.tools.findOrder.definition=lookupOrder|enrich")
			.run(context -> {
				ToolCallback tool = tool(context.getBean(ToolCallbackProvider.class), "findOrder");
				assertThat(tool.getToolDefinition().description()).isEqualTo("Invokes the 'lookupOrder|enrich' function.");
				assertThat(tool.getToolDefinition().inputSchema()).contains("\"orderId\"").doesNotContain("\"input\"");
				assertThat(tool.getToolMetadata().returnDirect()).isFalse();
				assertThat(json(context, tool.call("{\"orderId\":\"42\"}")))
					.isEqualTo(Map.of("orderId", "42", "status", "ENRICHED"));
			});
	}

	@Test
	public void passesPayloadOfMessageFunction() {
		this.runner.withPropertyValues("spring.cloud.function.ai.tools.receipt.return-direct=true")
			.run(context -> {
				ToolCallback tool = tool(context.getBean(ToolCallbackProvider.class), "receipt");
				assertThat(tool.getToolMetadata().returnDirect()).isTrue();
				assertThat(tool.getToolDefinition().inputSchema()).contains("\"quantity\"");
				assertThat(json(context, tool.call("{\"orderId\":\"7\",\"quantity\":2}")))
					.isEqualTo(Map.of("orderId", "7", "status", "RECEIVED 2"));
			});
	}

	@Test
	public void invokesConsumerAndSupplier() {
		this.runner.withPropertyValues("spring.cloud.function.ai.tools.audit.definition=audit",
				"spring.cloud.function.ai.tools.clock.definition=clock")
			.run(context -> {
				ToolCallbackProvider provider = context.getBean(ToolCallbackProvider.class);
				assertThat(tool(provider, "audit").call("{\"orderId\":\"9\",\"quantity\":1}")).isEqualTo("\"Done\"");
				assertThat(context.getBean(SampleFunctions.class).audited).containsExactly(new Order("9", 1));
				ToolCallback clock = tool(provider, "clock");
				assertThat(clock.getToolDefinition().inputSchema()).isEqualTo("{\"type\":\"object\",\"properties\":{}}");
				assertThat(clock.call("{}")).isEqualTo("\"12:00\"");
			});
	}

	@Test
	public void refusesUnknownFunction() {
		assertStartupFailure("spring.cloud.function.ai.tools.missing.definition=uppercase|missing",
				"Tool 'missing' can not be published: function definition 'uppercase|missing' refers to 'missing', "
						+ "which cannot be looked up in the FunctionCatalog");
	}

	@Test
	public void refusesRoutingFunction() {
		assertStartupFailure("spring.cloud.function.ai.tools.route.definition=functionRouter",
				"refers to 'functionRouter', which is the routing function");
		assertStartupFailure("spring.cloud.function.ai.tools.route.definition=uppercase|functionRouter",
				"refers to 'functionRouter', which is the routing function");
	}

	@Test
	public void refusesReactiveAndMultiArityFunctions() {
		assertStartupFailure("spring.cloud.function.ai.tools.echo.definition=reactiveEcho",
				"is reactive, which tools do not support");
		assertStartupFailure("spring.cloud.function.ai.tools.both.definition=uppercase,clock",
				"has several inputs or outputs, which tools do not support");
	}

	@Test
	public void refusesNameThatOnlyTheSingleFunctionFallbackResolves() {
		new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(ContextFunctionCatalogAutoConfiguration.class,
					JacksonAutoConfiguration.class, FunctionAiAutoConfiguration.class))
			.withUserConfiguration(SingleFunction.class)
			.withPropertyValues("spring.cloud.function.ai.tools.upcase.description=Upper-cases text")
			.run(context -> assertThat(context).hasFailed()
				.getFailure()
				.rootCause()
				.hasMessageContaining("refers to 'upcase', which cannot be looked up in the FunctionCatalog"));
	}

	@Test
	public void passesWrappedNumberAndIgnoresWhitespaceInDefinition() {
		this.runner.withPropertyValues("spring.cloud.function.ai.tools.squareAndQuote.definition= square | quote ")
			.run(context -> assertThat(tool(context.getBean(ToolCallbackProvider.class), "squareAndQuote")
				.call("{\"input\":4}")).isEqualTo("\"16!\""));
	}

	@Test
	public void passesWrappedStringToNonStringType() {
		this.runner.withPropertyValues("spring.cloud.function.ai.tools.paint.description=Paints")
			.run(context -> assertThat(tool(context.getBean(ToolCallbackProvider.class), "paint")
				.call("{\"input\":\"RED\"}")).isEqualTo("\"painted RED\""));
	}

	@Test
	public void invokesFunctionWithWildcardMessageInput() {
		this.runner.withPropertyValues("spring.cloud.function.ai.tools.echo.description=Echoes")
			.run(context -> {
				ToolCallback tool = tool(context.getBean(ToolCallbackProvider.class), "echo");
				assertThat(tool.call("{\"input\":\"hi\"}")).isEqualTo("\"hi\"");
			});
	}

	@Test
	public void invokesExplicitlyNamedPojoFunction() {
		this.runner.withPropertyValues("spring.cloud.function.ai.tools.greeter.description=Greets")
			.run(context -> assertThat(tool(context.getBean(ToolCallbackProvider.class), "greeter")
				.call("{\"input\":\"Ann\"}")).isEqualTo("\"Hello Ann\""));
	}

	@Test
	public void modelInputNeverBecomesMessageHeader() {
		this.runner.withPropertyValues("spring.cloud.function.ai.tools.headerNames.description=Lists headers")
			.run(context -> {
				String result = tool(context.getBean(ToolCallbackProvider.class), "headerNames")
					.call("{\"orderId\":\"1\",\"quantity\":1,\"tenant\":\"acme\",\"contentType\":\"text/evil\"}");
				assertThat(context.getBean(JsonMapper.class).<List<String>>fromJson(result, List.class))
					.doesNotContain("tenant", "orderId")
					.contains("contentType");
				assertThat(context.getBean(SampleFunctions.class).contentTypes).containsExactly("application/json");
			});
	}

	@Test
	public void reportsInvalidInputAsToolExecutionException() {
		this.runner.withPropertyValues("spring.cloud.function.ai.tools.uppercase.description=Upper-cases text")
			.run(context -> assertThatExceptionOfType(ToolExecutionException.class)
				.isThrownBy(() -> tool(context.getBean(ToolCallbackProvider.class), "uppercase").call("{}"))
				.withRootCauseInstanceOf(IllegalArgumentException.class)
				.withStackTraceContaining("Tool input must have the 'input' property"));
	}

	@Test
	public void invokesFunctionThroughAroundWrapper() {
		this.runner.withUserConfiguration(RecordingAroundWrapper.class)
			.withPropertyValues("spring.cloud.function.ai.tools.uppercase.description=Upper-cases text")
			.run(context -> {
				assertThat(tool(context.getBean(ToolCallbackProvider.class), "uppercase").call("{\"input\":\"hi\"}"))
					.isEqualTo("\"HI\"");
				assertThat(context.getBean(RecordingAroundWrapper.class).definitions).containsExactly("uppercase");
			});
	}

	private void assertStartupFailure(String property, String message) {
		this.runner.withPropertyValues(property)
			.run(context -> assertThat(context).hasFailed()
				.getFailure()
				.rootCause()
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining(message));
	}

	private static ToolCallback tool(ToolCallbackProvider provider, String name) {
		for (ToolCallback tool : provider.getToolCallbacks()) {
			if (tool.getToolDefinition().name().equals(name)) {
				return tool;
			}
		}
		throw new AssertionError("No tool named " + name);
	}

	private static Map<?, ?> json(ApplicationContext context, String json) {
		return context.getBean(JsonMapper.class).fromJson(json, Map.class);
	}

	public record OrderRequest(String orderId) {
	}

	public record Order(String orderId, int quantity) {
	}

	public record Receipt(String orderId, String status) {
	}

	@Configuration(proxyBeanMethods = false)
	static class SampleFunctions {

		final List<Order> audited = new CopyOnWriteArrayList<>();

		final List<String> contentTypes = new CopyOnWriteArrayList<>();

		@Bean
		Function<String, String> uppercase() {
			return String::toUpperCase;
		}

		@Bean
		Function<OrderRequest, Order> lookupOrder() {
			return request -> new Order(request.orderId(), 3);
		}

		@Bean
		Function<Order, Receipt> enrich() {
			return order -> new Receipt(order.orderId(), "ENRICHED");
		}

		@Bean
		Function<Message<Order>, Receipt> receipt() {
			return message -> new Receipt(message.getPayload().orderId(), "RECEIVED " + message.getPayload().quantity());
		}

		@Bean
		Consumer<Order> audit() {
			return this.audited::add;
		}

		@Bean
		Supplier<String> clock() {
			return () -> "12:00";
		}

		@Bean
		Function<Flux<String>, Flux<String>> reactiveEcho() {
			return flux -> flux;
		}

		@Bean
		Function<Integer, Integer> square() {
			return value -> value * value;
		}

		@Bean
		Function<Integer, String> quote() {
			return value -> value + "!";
		}

		@Bean
		Function<Color, String> paint() {
			return color -> "painted " + color;
		}

		@Bean
		Function<Message<?>, String> echo() {
			return message -> message.getPayload() instanceof byte[] bytes ? new String(bytes) : String.valueOf(message.getPayload());
		}

		@Bean
		Greeter greeter() {
			return new Greeter();
		}

		@Bean
		Function<Message<Order>, List<String>> headerNames() {
			return message -> {
				this.contentTypes.add(String.valueOf(message.getHeaders().get(MessageHeaders.CONTENT_TYPE)));
				return List.copyOf(message.getHeaders().keySet());
			};
		}

	}

	public enum Color {

		RED, GREEN

	}

	public static class Greeter {

		public String greet(String name) {
			return "Hello " + name;
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class SingleFunction {

		@Bean
		Function<String, String> uppercase() {
			return String::toUpperCase;
		}

	}

	static class RecordingAroundWrapper extends FunctionAroundWrapper {

		final List<String> definitions = new CopyOnWriteArrayList<>();

		@Override
		protected Object doApply(Object input, FunctionInvocationWrapper targetFunction) {
			this.definitions.add(targetFunction.getFunctionDefinition());
			return targetFunction.apply(input);
		}

	}

}
