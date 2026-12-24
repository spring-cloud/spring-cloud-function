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

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;

import org.springframework.ai.mcp.server.common.autoconfigure.ToolCallbackConverterAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerProperties;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.function.context.config.ContextFunctionCatalogAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.ResolvableType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Spring AI's MCP server auto-configuration turns the provider into MCP server tools.
 *
 * @author Oleksii Fenin
 */
public class FunctionToolMcpServerTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(ContextFunctionCatalogAutoConfiguration.class,
				JacksonAutoConfiguration.class, FunctionAiAutoConfiguration.class,
				ToolCallbackConverterAutoConfiguration.class))
		.withUserConfiguration(FunctionCatalogToolCallbackProviderTests.SampleFunctions.class,
				McpServerPropertiesConfiguration.class)
		.withPropertyValues("spring.cloud.function.ai.tools.uppercase.description=Upper-cases text");

	@Test
	public void functionToolIsListedAndCallableAsMcpServerTool() {
		this.runner.run(context -> {
			List<SyncToolSpecification> tools = context.<List<SyncToolSpecification>>getBeanProvider(
					ResolvableType.forClassWithGenerics(List.class, SyncToolSpecification.class)).getObject();
			assertThat(tools).singleElement().satisfies(tool -> {
				assertThat(tool.tool().name()).isEqualTo("uppercase");
				assertThat(tool.tool().description()).isEqualTo("Upper-cases text");
				assertThat(tool.tool().inputSchema()).containsEntry("required", List.of("input"));
				McpSchema.CallToolResult result = tool.callHandler()
					.apply(mock(McpSyncServerExchange.class), new McpSchema.CallToolRequest("uppercase", Map.of("input", "hello")));
				assertThat(result.isError()).isFalse();
				assertThat(result.content()).singleElement()
					.isInstanceOfSatisfying(McpSchema.TextContent.class, text -> assertThat(text.text()).isEqualTo("\"HELLO\""));
			});
		});
	}

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(McpServerProperties.class)
	static class McpServerPropertiesConfiguration {

	}

}
