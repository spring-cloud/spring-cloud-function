/*
 * Copyright 2021-present the original author or authors.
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

package org.springframework.cloud.function.actuator;

import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.cloud.function.context.FunctionCatalog;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Description;

import static org.assertj.core.api.Assertions.assertThat;

/**
 *
 * @author Oleg Zhurakousky
 * @author Chetan Marisetty
 */

public class FunctionsEndpointTests {

	@Test
	public void ensureIneligibleFunctionWontCauseNPE() {
		ApplicationContext context = new SpringApplicationBuilder(SampleConfiguration.class)
				.run("--spring.cloud.function.ineligible-definitions=echo,uppercase",
						"--spring.main.lazy-initialization=true");
		FunctionCatalog catalog = context.getBean(FunctionCatalog.class);
		FunctionsEndpoint endpoint = new FunctionsEndpoint(catalog);
		Map<String, Map<String, Object>> allFunctionsinCatalog = endpoint.listAll();
		// implicit assertion - no NPE
		assertThat(allFunctionsinCatalog.size()).isEqualTo(2);
		assertThat(allFunctionsinCatalog.containsKey("functionRouter"));
		assertThat(allFunctionsinCatalog.containsKey("reverse"));
	}

	@SuppressWarnings("unchecked")
	@Test
	public void descriptionAndInputSchemaAreExposed() {
		try (ConfigurableApplicationContext context = new SpringApplicationBuilder(DescribedConfiguration.class)
				.run("--spring.main.lazy-initialization=true")) {
			FunctionsEndpoint endpoint = new FunctionsEndpoint(context.getBean(FunctionCatalog.class));
			Map<String, Map<String, Object>> allFunctions = endpoint.listAll();

			Map<String, Object> uppercase = allFunctions.get("uppercase");
			assertThat(uppercase).containsEntry("description", "Converts the text to upper case");
			Map<String, Object> schema = (Map<String, Object>) uppercase.get("input-schema");
			assertThat(schema).containsEntry("type", "string");
			assertThat(schema).containsEntry("$schema", "https://json-schema.org/draft/2020-12/schema");

			Map<String, Object> reverse = allFunctions.get("reverse");
			assertThat(reverse).doesNotContainKey("description");
			assertThat(reverse).containsKey("input-schema");

			Map<String, Object> words = allFunctions.get("words");
			assertThat(words).containsEntry("description", "Supplies words");
			assertThat(words).doesNotContainKey("input-schema");
		}
	}

	@EnableAutoConfiguration
	@Configuration
	public static class SampleConfiguration {

		@Bean
		public Function<String, String> echo() {
			return v -> v;
		}

		@Bean
		public Function<String, String> uppercase() {
			return v -> v.toUpperCase(Locale.ROOT);
		}

		@Bean
		public Function<String, String> reverse() {
			return v -> new StringBuilder(v).reverse().toString();
		}
	}

	@EnableAutoConfiguration
	@Configuration
	public static class DescribedConfiguration {

		@Bean
		@Description("Converts the text to upper case")
		public Function<String, String> uppercase() {
			return v -> v.toUpperCase(Locale.ROOT);
		}

		@Bean
		public Function<String, String> reverse() {
			return v -> new StringBuilder(v).reverse().toString();
		}

		@Bean
		@Description("Supplies words")
		public Supplier<String> words() {
			return () -> "hello";
		}

	}
}
