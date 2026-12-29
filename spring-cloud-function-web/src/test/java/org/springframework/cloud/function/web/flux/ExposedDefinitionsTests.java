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

package org.springframework.cloud.function.web.flux;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.cloud.function.web.RestApplication;
import org.springframework.cloud.function.web.flux.ExposedDefinitionsTests.ExposureConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.RequestEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ContextConfiguration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that functions not listed in 'spring.cloud.function.exposed-definitions' are not reachable (GH-1594).
 *
 * @author Chetan Marisetty
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
		"spring.main.web-application-type=reactive",
		"spring.cloud.function.exposed-definitions=uppercase, reverse|uppercase" })
@ContextConfiguration(classes = { RestApplication.class, ExposureConfiguration.class })
@AutoConfigureTestRestTemplate
public class ExposedDefinitionsTests {

	@Autowired
	private TestRestTemplate rest;

	@Autowired
	private ExposureConfiguration config;

	@BeforeEach
	public void init() {
		this.config.invoked.clear();
	}

	@Test
	public void listedFunctionIsServed() throws Exception {
		ResponseEntity<String> result = post("/uppercase");

		assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(result.getBody()).isEqualTo("HELLO");
	}

	@Test
	public void listedCompositionIsServed() throws Exception {
		ResponseEntity<String> result = post("/reverse,uppercase");

		assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(result.getBody()).isEqualTo("OLLEH");
	}

	@Test
	public void unlistedFunctionIsNotFoundOnGet() throws Exception {
		ResponseEntity<String> result = this.rest.exchange(RequestEntity.get(new URI("/secret/hello")).build(), String.class);

		assertThat(result.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(this.config.invoked).isEmpty();
	}

	@Test
	public void unlistedFunctionIsNotInvokedOnPost() throws Exception {
		ResponseEntity<String> result = post("/secret");

		// no function handler matches; the status is whatever the container answers for an unmapped POST
		assertThat(result.getStatusCode().is4xxClientError()).isTrue();
		assertThat(this.config.invoked).isEmpty();
	}

	@Test
	public void compositionInUnlistedOrderIsNotInvoked() throws Exception {
		ResponseEntity<String> result = post("/uppercase,reverse");

		assertThat(result.getStatusCode().is4xxClientError()).isTrue();
	}

	@Test
	public void unlistedRouterIsNotInvoked() throws Exception {
		ResponseEntity<String> result = post("/functionRouter");

		assertThat(result.getStatusCode().is4xxClientError()).isTrue();
		assertThat(this.config.invoked).isEmpty();
	}

	private ResponseEntity<String> post(String path) throws Exception {
		return this.rest.exchange(RequestEntity.post(new URI(path)).contentType(MediaType.TEXT_PLAIN).body("hello"), String.class);
	}

	@EnableAutoConfiguration
	@org.springframework.boot.test.context.TestConfiguration
	protected static class ExposureConfiguration {

		private final List<String> invoked = new ArrayList<>();

		@Bean
		public Function<String, String> uppercase() {
			return v -> v.toUpperCase(Locale.ROOT);
		}

		@Bean
		public Function<String, String> reverse() {
			return v -> new StringBuilder(v).reverse().toString();
		}

		@Bean
		public Function<String, String> secret() {
			return v -> {
				this.invoked.add("secret");
				return v;
			};
		}

	}

}
