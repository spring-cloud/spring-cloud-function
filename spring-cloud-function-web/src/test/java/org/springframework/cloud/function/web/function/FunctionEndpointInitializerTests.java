/*
 * Copyright 2019-present the original author or authors.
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

package org.springframework.cloud.function.web.function;

import java.net.ConnectException;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.cloud.function.context.FunctionRegistration;
import org.springframework.cloud.function.context.FunctionalSpringApplication;
import org.springframework.cloud.function.context.catalog.FunctionTypeUtils;
import org.springframework.cloud.function.context.config.ContextFunctionCatalogInitializer;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.server.WebExceptionHandler;
import org.springframework.web.server.adapter.HttpWebHandlerAdapter;
import org.springframework.web.server.adapter.WebHttpHandlerBuilder;
import org.springframework.web.util.UriComponentsBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.awaitility.Awaitility.await;

/**
*
* @author Oleg Zhurakousky
* @author Chris Bono
* @since 2.1
*/
public class FunctionEndpointInitializerTests {

	@SuppressWarnings({ "rawtypes", "unchecked" })
	@Test
	public void testEmptyBodyRequestParameters() throws Exception {
		int port = startServerAndWaitForPort(BeansConfiguration.class, false);
		TestRestTemplate testRestTemplate = new TestRestTemplate();
		Map<String, String> params = new HashMap<>();
		params.put("fname", "Jim");
		params.put("lname", "Lahey");

		HttpHeaders headers = new HttpHeaders();
		headers.set("Accept", "application/json");
		HttpEntity entity = new HttpEntity<>(headers);

		String urlTemplate = UriComponentsBuilder.fromUriString("http://localhost:" + port + "/nullPayload")
				.queryParam("fname", "Jim").queryParam("lname", "Lahey").encode().toUriString();

		ResponseEntity<String> response = testRestTemplate.exchange(urlTemplate, HttpMethod.GET, entity, String.class);
		String res = response.getBody();
		assertThat(res).contains("Jim");
		assertThat(res).contains("Lahey");
	}

	@Test
	public void testMethodAllowListIsEnforced() throws Exception {
		int port = startServerAndWaitForPort(ApplicationConfiguration.class,
				"--spring.cloud.function.http.POST=uppercase", "--spring.cloud.function.http.GET=reverse");
		TestRestTemplate testRestTemplate = new TestRestTemplate();
		ResponseEntity<String> response = testRestTemplate
				.postForEntity(new URI("http://localhost:" + port + "/uppercase"), "stressed", String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(response.getBody()).isEqualTo("STRESSED");
		response = testRestTemplate.postForEntity(new URI("http://localhost:" + port + "/reverse"), "stressed", String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
		response = testRestTemplate.getForEntity(new URI("http://localhost:" + port + "/reverse/stressed"), String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(response.getBody()).isEqualTo("desserts");
		response = testRestTemplate.getForEntity(new URI("http://localhost:" + port + "/uppercase/stressed"), String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
	}

	@Test
	public void testExposedDefinitionsAreEnforced() throws Exception {
		int port = startServerAndWaitForPort(ApplicationConfiguration.class,
				"--spring.cloud.function.exposed-definitions=uppercase");
		TestRestTemplate testRestTemplate = new TestRestTemplate();
		ResponseEntity<String> response = testRestTemplate
				.postForEntity(new URI("http://localhost:" + port + "/uppercase"), "stressed", String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(response.getBody()).isEqualTo("STRESSED");
		response = testRestTemplate.getForEntity(new URI("http://localhost:" + port + "/uppercase/stressed"), String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		response = testRestTemplate.postForEntity(new URI("http://localhost:" + port + "/reverse"), "stressed", String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		response = testRestTemplate.getForEntity(new URI("http://localhost:" + port + "/reverse/stressed"), String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
	}

	@Test
	public void testPrefixIsEnforced() throws Exception {
		int port = startServerAndWaitForPort(ApplicationConfiguration.class, "--spring.cloud.function.web.path=/api");
		TestRestTemplate testRestTemplate = new TestRestTemplate();
		ResponseEntity<String> response = testRestTemplate
				.postForEntity(new URI("http://localhost:" + port + "/api/uppercase"), "stressed", String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(response.getBody()).isEqualTo("STRESSED");
		response = testRestTemplate.postForEntity(new URI("http://localhost:" + port + "/uppercase"), "stressed", String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		response = testRestTemplate.postForEntity(new URI("http://localhost:" + port + "/apiuppercase"), "stressed", String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		response = testRestTemplate.getForEntity(new URI("http://localhost:" + port + "/api/reverse/stressed"), String.class);
		assertThat(response.getBody()).isEqualTo("desserts");
		response = testRestTemplate.getForEntity(new URI("http://localhost:" + port + "/reverse/stressed"), String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
	}

	@Test
	public void testNonExistingFunction() throws Exception {
		int port = startServerAndWaitForPort(ApplicationConfiguration.class);
		TestRestTemplate testRestTemplate = new TestRestTemplate();
		ResponseEntity<String> response = testRestTemplate
				.postForEntity(new URI("http://localhost:" + port + "/foo"), "stressed", String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
	}

	@Test
	public void testConsumerMapping() throws Exception {
		int port = startServerAndWaitForPort(ConsumerConfiguration.class);
		TestRestTemplate testRestTemplate = new TestRestTemplate();
		ResponseEntity<String> response = testRestTemplate
				.postForEntity(new URI("http://localhost:" + port + "/uppercase"), "stressed", String.class);
		assertThat(response.getBody()).isNull();
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
	}

	@Test
	public void testSingleFunctionMapping() throws Exception {
		int port = startServerAndWaitForPort(ApplicationConfiguration.class);
		TestRestTemplate testRestTemplate = new TestRestTemplate();
		ResponseEntity<String> response = testRestTemplate
				.postForEntity(new URI("http://localhost:" + port + "/uppercase"), "stressed", String.class);
		assertThat(response.getBody()).isEqualTo("STRESSED");
		response = testRestTemplate.postForEntity(new URI("http://localhost:" + port + "/reverse"), "stressed", String.class);
		assertThat(response.getBody()).isEqualTo("desserts");
	}

	@Test
	public void testCompositionFunctionMapping() throws Exception {
		int port = startServerAndWaitForPort(ApplicationConfiguration.class);
		TestRestTemplate testRestTemplate = new TestRestTemplate();
		ResponseEntity<String> response = testRestTemplate
				.postForEntity(new URI("http://localhost:" + port + "/uppercase,lowercase,reverse"), "stressed", String.class);
		assertThat(response.getBody()).isEqualTo("desserts");
	}

	@Test
	public void testGetWithtFunction() throws Exception {
		int port = startServerAndWaitForPort(ApplicationConfiguration.class);
		TestRestTemplate testRestTemplate = new TestRestTemplate();
		ResponseEntity<String> response = testRestTemplate
				.getForEntity(new URI("http://localhost:" + port + "/reverse/stressed"), String.class);
		assertThat(response.getBody()).isEqualTo("desserts");
	}

	@Test
	public void testGetWithtSupplier() throws Exception {
		int port = startServerAndWaitForPort(ApplicationConfiguration.class);
		TestRestTemplate testRestTemplate = new TestRestTemplate();
		ResponseEntity<String> response = testRestTemplate
				.getForEntity(new URI("http://localhost:" + port + "/supplier"), String.class);
		assertThat(response.getBody()).isEqualTo("Jim Lahey");
	}

	@Test
	public void testServerStopsWhenContextIsClosed() {
		ConfigurableApplicationContext context = FunctionalSpringApplication.run(ApplicationConfiguration.class, "--server.port=0");
		await().atMost(Duration.ofSeconds(5))
			.until(() -> context.getEnvironment().getProperty("local.server.port") != null);
		int port = Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));

		context.close();

		await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
			assertThatExceptionOfType(ConnectException.class).isThrownBy(() -> new Socket("localhost", port).close()));
	}

	@Test
	public void testMissingWebExceptionHandler() {
		try (GenericApplicationContext context = functionalContext("server.port=-1")) {
			context.removeBeanDefinition(context.getBeanFactory().getBeanNamesForType(WebExceptionHandler.class)[0]);

			context.refresh();

			WebTestClient.bindToWebHandler(context.getBean(HttpWebHandlerAdapter.class)).build()
				.post().uri("/foo").bodyValue("stressed").exchange().expectStatus().isNotFound();
		}
	}

	@Test
	public void testMissingHttpHandler() {
		try (GenericApplicationContext context = functionalContext("server.port=0")) {
			context.removeBeanDefinition(WebHttpHandlerBuilder.WEB_HANDLER_BEAN_NAME);

			assertThatNoException().isThrownBy(context::refresh);
		}
	}

	private GenericApplicationContext functionalContext(String... properties) {
		GenericApplicationContext context = new GenericApplicationContext();
		TestPropertyValues.of(properties).and("spring.functional.enabled=true").applyTo(context);
		new ContextFunctionCatalogInitializer().initialize(context);
		new FunctionEndpointInitializer().initialize(context);
		return context;
	}

	private int startServerAndWaitForPort(Class<?> primaryAppConfig, boolean functional, String... args) throws InterruptedException {
		String[] allArgs = new String[args.length + 1];
		allArgs[0] = "--server.port=0";
		System.arraycopy(args, 0, allArgs, 1, args.length);
		ConfigurableApplicationContext context = functional
				? FunctionalSpringApplication.run(primaryAppConfig, allArgs)
						: SpringApplication.run(primaryAppConfig, allArgs);
		await()
			.pollDelay(Duration.ofMillis(500))
			.pollInterval(Duration.ofMillis(500))
			.atMost(Duration.ofSeconds(3))
			.untilAsserted(() -> {
				String port = context.getEnvironment().getProperty("local.server.port");
				assertThat(port).as("Unable to get 'local.server.port' - server may not have started up").isNotEmpty();
			});
		return Integer.valueOf(context.getEnvironment().getProperty("local.server.port"));
	}

	private int startServerAndWaitForPort(Class<?> primaryAppConfig, String... args) throws InterruptedException {
		return this.startServerAndWaitForPort(primaryAppConfig, true, args);
	}

	@SpringBootConfiguration
	protected static class ConsumerConfiguration
			implements ApplicationContextInitializer<GenericApplicationContext> {

		public Consumer<String> consume() {
			return System.out::println;
		}

		@Override
		public void initialize(GenericApplicationContext applicationContext) {

			applicationContext.registerBean("consume", FunctionRegistration.class,
					() -> new FunctionRegistration<>(consume())
						.type(ResolvableType.forClassWithGenerics(Consumer.class, String.class).getType()));
		}

	}

	@EnableAutoConfiguration
	@Configuration
	protected static class BeansConfiguration {
		@Bean
		public BiFunction<String, Map<String, Object>, Map<String, Object>> nullPayload() {
			return (p, h) -> h;
		}
	}


	@SpringBootConfiguration
	protected static class ApplicationConfiguration
			implements ApplicationContextInitializer<GenericApplicationContext> {

		public Supplier<String> supplier() {
			return () -> "Jim Lahey";
		}

		public Function<String, String> uppercase() {
			return s -> s.toUpperCase(Locale.ROOT);
		}

		public Function<String, String> lowercase() {
			return s -> s.toLowerCase(Locale.ROOT);
		}

		public Function<String, String> reverse() {
			return s -> new StringBuilder(s).reverse().toString();
		}

		@Override
		public void initialize(GenericApplicationContext applicationContext) {

			applicationContext.registerBean("uppercase", FunctionRegistration.class,
					() -> new FunctionRegistration<>(uppercase())
						.type(FunctionTypeUtils.functionType(String.class, String.class)));
			applicationContext.registerBean("reverse", FunctionRegistration.class,
					() -> new FunctionRegistration<>(reverse())
						.type(FunctionTypeUtils.functionType(String.class, String.class)));
			applicationContext.registerBean("lowercase", FunctionRegistration.class,
					() -> new FunctionRegistration<>(lowercase())
						.type(FunctionTypeUtils.functionType(String.class, String.class)));
			applicationContext.registerBean("supplier", FunctionRegistration.class,
					() -> new FunctionRegistration<>(supplier())
						.type(FunctionTypeUtils.supplierType(String.class)));
		}

	}

}
