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

package org.springframework.cloud.function.context.config;

import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import org.springframework.cloud.function.context.FunctionCatalog;
import org.springframework.cloud.function.context.FunctionProperties;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Tests for the handling of expressions and of unexpected input by {@link RoutingFunction}.
 *
 * @author Oleg Zhurakousky
 */
public class RoutingFunctionRobustnessTests {

	private static RoutingFunction router(FunctionProperties properties) {
		return new RoutingFunction(mock(FunctionCatalog.class), properties, null, null);
	}

	@Test
	public void failureToEstablishRouteDoesNotExposeThePayloadOrHeaderValues() {
		Message<String> message = MessageBuilder.withPayload("payload-secret")
			.setHeader("Authorization", "Bearer header-secret").setHeader("x-custom", "custom-secret").build();
		assertThatThrownBy(() -> router(new FunctionProperties()).apply(message))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Failed to establish route")
			.hasMessageContaining("java.lang.String")
			.hasMessageContaining("Authorization")
			.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain("payload-secret", "header-secret",
					"custom-secret"));
	}

	@Test
	public void failureNamesTheExpressionThatWasEvaluated() {
		Message<String> message = MessageBuilder.withPayload("x")
			.setHeader("spring.cloud.function.routing-expression", "headers['missing']").build();
		assertThatThrownBy(() -> router(new FunctionProperties()).apply(message))
			.hasMessageContaining("headers['missing']");
		Message<String> unknown = MessageBuilder.withPayload("x")
			.setHeader("spring.cloud.function.routing-expression", "'nosuchfunction'").build();
		assertThatThrownBy(() -> router(new FunctionProperties()).apply(unknown))
			.hasMessageContaining("'nosuchfunction'");
	}

	@Test
	public void parsedExpressionsAreReusedAndTheirNumberIsBounded() {
		RoutingFunction router = router(new FunctionProperties());
		Message<String> same = MessageBuilder.withPayload("x")
			.setHeader("spring.cloud.function.routing-expression", "'same'").build();
		for (int i = 0; i < 5; i++) {
			assertThatThrownBy(() -> router.apply(same)).isInstanceOf(IllegalArgumentException.class);
		}
		assertThat(router.parsedExpressionCount()).isEqualTo(1);

		IntStream.range(0, 2000).forEach(i -> {
			Message<String> unique = MessageBuilder.withPayload("x")
				.setHeader("spring.cloud.function.routing-expression", "'f" + i + "'").build();
			assertThatThrownBy(() -> router.apply(unique)).isInstanceOf(IllegalArgumentException.class);
		});
		assertThat(router.parsedExpressionCount()).isLessThanOrEqualTo(256);
	}

	@Test
	public void veryLongHeaderExpressionIsRejected() {
		String expression = "'" + "a".repeat(20_000) + "'";
		Message<String> message = MessageBuilder.withPayload("x")
			.setHeader("spring.cloud.function.routing-expression", expression).build();
		assertThatThrownBy(() -> router(new FunctionProperties()).apply(message))
			.hasMessageNotContaining("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
	}

}
