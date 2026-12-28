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

import java.util.Map;

import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionMessage;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.cloud.function.context.FunctionCatalog;
import org.springframework.cloud.function.context.config.ContextFunctionCatalogAutoConfiguration;
import org.springframework.cloud.function.json.JsonMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Publishes the catalog functions listed under {@code spring.cloud.function.ai.tools} as a
 * {@link FunctionCatalogToolCallbackProvider}. Without that property no provider is created.
 *
 * @author Oleksii Fenin
 * @since 5.1.2
 */
@AutoConfiguration(after = ContextFunctionCatalogAutoConfiguration.class)
@ConditionalOnClass(ToolCallbackProvider.class)
@EnableConfigurationProperties(FunctionAiProperties.class)
public class FunctionAiAutoConfiguration {

	@Bean
	@ConditionalOnMissingBean
	@Conditional(OnToolsConfiguredCondition.class)
	public FunctionCatalogToolCallbackProvider functionCatalogToolCallbackProvider(FunctionCatalog functionCatalog,
			FunctionAiProperties properties, JsonMapper jsonMapper) {
		return new FunctionCatalogToolCallbackProvider(functionCatalog, properties, jsonMapper);
	}

	static class OnToolsConfiguredCondition extends SpringBootCondition {

		private static final String TOOLS_PROPERTY = FunctionAiProperties.PREFIX + ".tools";

		@Override
		public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
			ConditionMessage.Builder message = ConditionMessage.forCondition("Function tools");
			boolean configured = Binder.get(context.getEnvironment())
				.bind(TOOLS_PROPERTY, Bindable.mapOf(String.class, FunctionAiProperties.Tool.class))
				.map(Map::isEmpty)
				.map(empty -> !empty)
				.orElse(false);
			return configured ? ConditionOutcome.match(message.found("property").items(TOOLS_PROPERTY))
					: ConditionOutcome.noMatch(message.didNotFind("property").items(TOOLS_PROPERTY));
		}

	}

}
