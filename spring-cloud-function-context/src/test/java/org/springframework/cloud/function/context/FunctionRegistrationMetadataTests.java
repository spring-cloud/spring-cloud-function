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

package org.springframework.cloud.function.context;

import java.lang.reflect.Type;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Description;
import org.springframework.core.ResolvableType;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Chetan Marisetty
 */
public class FunctionRegistrationMetadataTests {

	@Test
	public void explicitMetadataIsReturned() {
		FunctionRegistration<Function<String, String>> registration =
				new FunctionRegistration<Function<String, String>>(v -> v, "echo")
					.type(stringFunctionType())
					.description("Echoes the input")
					.inputSchema("{\"type\":\"string\",\"maxLength\":5}");
		assertThat(registration.getDescription()).isEqualTo("Echoes the input");
		assertThat(registration.getInputSchema()).isEqualTo("{\"type\":\"string\",\"maxLength\":5}");
	}

	@Test
	public void inputSchemaIsDerivedFromTypeWhenNotSet() {
		FunctionRegistration<Function<Greeting, String>> registration =
				new FunctionRegistration<Function<Greeting, String>>(Greeting::getName, "greet")
					.type(ResolvableType.forClassWithGenerics(Function.class, Greeting.class, String.class).getType());
		assertThat(registration.getDescription()).isNull();
		assertThat(registration.getInputSchema()).contains("\"type\":\"object\"").contains("\"name\"");
		// switching the type resets the derived schema
		registration.type(stringFunctionType());
		assertThat(registration.getInputSchema()).doesNotContain("\"name\"").contains("\"type\":\"string\"");
	}

	@Test
	public void inputSchemaIsNullWithoutType() {
		FunctionRegistration<Function<String, String>> registration = new FunctionRegistration<>(v -> v, "echo");
		assertThat(registration.getInputSchema()).isNull();
	}

	@Test
	public void catalogExposesRegistrationWithBeanDescription() {
		try (ConfigurableApplicationContext context = new SpringApplicationBuilder(DescribedFunctionsConfiguration.class)
				.run("--spring.main.lazy-initialization=true")) {
			FunctionCatalog catalog = context.getBean(FunctionCatalog.class);

			// no prior lookup: the registry must discover the bean on demand
			FunctionRegistration<?> greet = catalog.getRegistration("greet");
			assertThat(greet).isNotNull();
			assertThat(greet.getNames()).contains("greet");
			assertThat(greet.getDescription()).isEqualTo("Greets a person by name");
			assertThat(greet.getInputSchema()).contains("\"name\"");

			FunctionRegistration<?> plain = catalog.getRegistration("plain");
			assertThat(plain).isNotNull();
			assertThat(plain.getDescription()).isNull();

			assertThat(catalog.getRegistration("greet|plain")).isNull();
			assertThat(catalog.getRegistration("doesNotExist")).isNull();
			assertThat(catalog.getRegistration("")).isNull();
		}
	}

	@Test
	public void programmaticRegistrationKeepsExplicitDescription() {
		try (ConfigurableApplicationContext context = new SpringApplicationBuilder(DescribedFunctionsConfiguration.class)
				.run("--spring.main.lazy-initialization=true")) {
			FunctionRegistry registry = context.getBean(FunctionRegistry.class);
			registry.register(new FunctionRegistration<Function<String, String>>(v -> v, "manual")
					.type(stringFunctionType())
					.description("Registered manually"));
			assertThat(registry.getRegistration("manual").getDescription()).isEqualTo("Registered manually");
		}
	}

	private static Type stringFunctionType() {
		return ResolvableType.forClassWithGenerics(Function.class, String.class, String.class).getType();
	}

	@EnableAutoConfiguration
	@Configuration
	public static class DescribedFunctionsConfiguration {

		@Bean
		@Description("Greets a person by name")
		public Function<Greeting, String> greet() {
			return greeting -> "Hello " + greeting.getName();
		}

		@Bean
		public Function<String, String> plain() {
			return value -> value;
		}

	}

	public static class Greeting {

		private String name;

		public String getName() {
			return this.name;
		}

		public void setName(String name) {
			this.name = name;
		}

	}

}
