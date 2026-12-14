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

package org.springframework.cloud.function.web.util;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Mono;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cloud.function.context.catalog.SimpleFunctionRegistry.FunctionInvocationWrapper;
import org.springframework.cloud.function.web.FunctionHttpProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.Message;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for the HTTP method eligibility checks of {@link FunctionWebRequestProcessingHelper}.
 */
public class FunctionWebRequestProcessingHelperTests {

	@Test
	void everyFunctionIsValidWhenNoExplicitMappingsAreConfigured() {
		FunctionHttpProperties properties = new FunctionHttpProperties();

		for (String method : new String[] {"GET", "POST", "PUT", "DELETE"}) {
			assertThat(FunctionWebRequestProcessingHelper.isFunctionValidForMethod(method, "anyFunction", properties))
					.as(method).isTrue();
		}
	}

	@Test
	void onlyListedFunctionsAreValidWhenExplicitMappingsAreConfigured() {
		FunctionHttpProperties properties = new FunctionHttpProperties();
		properties.setPost("uppercase;reverse");

		assertThat(FunctionWebRequestProcessingHelper.isFunctionValidForMethod("POST", "uppercase", properties)).isTrue();
		assertThat(FunctionWebRequestProcessingHelper.isFunctionValidForMethod("POST", "reverse", properties)).isTrue();
		assertThat(FunctionWebRequestProcessingHelper.isFunctionValidForMethod("POST", "other", properties)).isFalse();
		// mappings are configured per method, so other methods are unaffected
		assertThat(FunctionWebRequestProcessingHelper.isFunctionValidForMethod("GET", "other", properties)).isTrue();
	}

	@Test
	void mappingsAreMatchedByWholeFunctionNameOnly() {
		FunctionHttpProperties properties = new FunctionHttpProperties();
		properties.setGet("uppercase");

		assertThat(FunctionWebRequestProcessingHelper.isFunctionValidForMethod("GET", "upper", properties)).isFalse();
		assertThat(FunctionWebRequestProcessingHelper.isFunctionValidForMethod("GET", "uppercase2", properties)).isFalse();
	}

	@Test
	void unsupportedHttpMethodIsNeverValid() {
		FunctionHttpProperties properties = new FunctionHttpProperties();

		assertThat(FunctionWebRequestProcessingHelper.isFunctionValidForMethod("PATCH", "anyFunction", properties)).isFalse();
	}

	@Test
	void assertFunctionValidForMethodAcceptsEligibleFunction() {
		FunctionHttpProperties properties = new FunctionHttpProperties();
		properties.setDelete("deleteConsumer");

		FunctionWebRequestProcessingHelper.assertFunctionValidForMethod("DELETE", wrapperOf("deleteConsumer"), properties);
	}

	@Test
	void assertFunctionValidForMethodRejectsIneligibleFunctionWithDescriptiveMessage() {
		FunctionHttpProperties properties = new FunctionHttpProperties();
		properties.setDelete("deleteConsumer");

		assertThatExceptionOfType(ResponseStatusException.class)
				.isThrownBy(() -> FunctionWebRequestProcessingHelper
						.assertFunctionValidForMethod("DELETE", wrapperOf("other"), properties))
				.satisfies(ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED))
				.withMessageContaining("Function 'other' is not eligible to be invoked via  DELETE  method");
	}

	@Test
	void isUnderPrefixRespectsPathSegmentBoundaries() {
		assertThat(FunctionWebRequestProcessingHelper.isUnderPrefix("/functions", "/functions")).isTrue();
		assertThat(FunctionWebRequestProcessingHelper.isUnderPrefix("/functions/foo", "/functions")).isTrue();
		assertThat(FunctionWebRequestProcessingHelper.isUnderPrefix("/functionsfoo", "/functions")).isFalse();
		assertThat(FunctionWebRequestProcessingHelper.isUnderPrefix("/foo", "/functions")).isFalse();
	}

	@Test
	void clientCannotSupplyOrOverwriteFrameworkHeaders() {
		FunctionInvocationWrapper function = mock(FunctionInvocationWrapper.class);
		when(function.apply(org.mockito.ArgumentMatchers.any())).thenReturn("result");
		HttpHeaders headers = new HttpHeaders();
		headers.add("http_request_param", "spoofed");
		headers.add("Scf-Func-Name", "spoofed");
		headers.add("scf-sink-url", "spoofed");
		headers.add("lambda-runtime", "spoofed");
		headers.add("x-custom", "custom");
		FunctionWrapper wrapper = new FunctionWrapper(function, "POST");
		wrapper.setHeaders(headers);
		wrapper.getParams().add("a", "b");

		try {
			FunctionWebRequestProcessingHelper.processRequest(wrapper, "hello", false, java.util.List.of(),
					java.util.List.of());
		}
		catch (RuntimeException ex) {
			// only the input message handed to the function matters here
		}

		ArgumentCaptor<Object> input = ArgumentCaptor.forClass(Object.class);
		verify(function).apply(input.capture());
		Message<?> message = (Message<?>) input.getValue();
		assertThat(message.getHeaders()).containsEntry("x-custom", "custom")
				.containsEntry("http_request_param", Map.of("a", "b"))
				.doesNotContainKeys("Scf-Func-Name", "scf-sink-url", "lambda-runtime");
	}

	@Test
	void repeatedRequestHeadersKeepAllValues() {
		HttpHeaders headers = new HttpHeaders();
		headers.add("x-foo", "1");
		headers.add("x-foo", "2");
		headers.add("x-single", "only");

		Message<?> message = inputMessageFor(headers, new LinkedMultiValueMap<>());

		assertThat(message.getHeaders()).containsEntry("x-foo", List.of("1", "2"))
				.containsEntry("x-single", "only");
	}

	@Test
	void repeatedRequestParamsKeepAllValues() {
		LinkedMultiValueMap<String, String> params = new LinkedMultiValueMap<>();
		params.add("a", "1");
		params.add("a", "2");
		params.add("b", "3");

		Message<?> message = inputMessageFor(new HttpHeaders(), params);

		assertThat(message.getHeaders()).containsEntry("http_request_param",
				Map.of("a", List.of("1", "2"), "b", "3"));
	}

	private static Message<?> inputMessageFor(HttpHeaders headers, LinkedMultiValueMap<String, String> params) {
		FunctionInvocationWrapper function = mock(FunctionInvocationWrapper.class);
		when(function.apply(org.mockito.ArgumentMatchers.any())).thenReturn("result");
		FunctionWrapper wrapper = new FunctionWrapper(function, "GET");
		wrapper.setHeaders(headers);
		wrapper.getParams().addAll(params);

		try {
			FunctionWebRequestProcessingHelper.processRequest(wrapper, "", false, List.of(), List.of());
		}
		catch (RuntimeException ex) {
			// only the input message handed to the function matters here
		}

		ArgumentCaptor<Object> input = ArgumentCaptor.forClass(Object.class);
		verify(function).apply(input.capture());
		return (Message<?>) input.getValue();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void consumerFailureIsLogged(CapturedOutput output) {
		FunctionInvocationWrapper function = mock(FunctionInvocationWrapper.class);
		when(function.isConsumer()).thenReturn(true);
		when(function.getFunctionDefinition()).thenReturn("failing");
		when(function.apply(org.mockito.ArgumentMatchers.any()))
				.thenReturn(Mono.error(new IllegalStateException("boom")));
		FunctionWrapper wrapper = new FunctionWrapper(function, "POST");
		wrapper.setHeaders(new HttpHeaders());

		Object response = Mono.from(FunctionWebRequestProcessingHelper.processRequest(wrapper, "hello", false,
				java.util.List.of(), java.util.List.of())).block();

		assertThat(((ResponseEntity<?>) response).getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
		assertThat(output).contains("Consumer 'failing' failed to process the request")
				.doesNotContain("onErrorDropped");
	}

	@Test
	void reservedHeaderNamesAreRecognisedIgnoringCase() {
		assertThat(HeaderUtils.isReservedHeader("http_request_param")).isTrue();
		assertThat(HeaderUtils.isReservedHeader("HTTP_Request_Param")).isTrue();
		assertThat(HeaderUtils.isReservedHeader("scf-func-name")).isTrue();
		assertThat(HeaderUtils.isReservedHeader("SCF-whatever")).isTrue();
		assertThat(HeaderUtils.isReservedHeader("lambdaRuntime")).isTrue();
		assertThat(HeaderUtils.isReservedHeader("x-scf")).isFalse();
		assertThat(HeaderUtils.isReservedHeader("accept")).isFalse();
	}

	private static FunctionWrapper wrapperOf(String functionDefinition) {
		FunctionInvocationWrapper function = mock(FunctionInvocationWrapper.class);
		when(function.getFunctionDefinition()).thenReturn(functionDefinition);
		return new FunctionWrapper(function, null);
	}

}
