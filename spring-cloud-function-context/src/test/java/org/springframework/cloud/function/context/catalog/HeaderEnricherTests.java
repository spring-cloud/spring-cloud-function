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

package org.springframework.cloud.function.context.catalog;

import java.util.Map;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.expression.Expression;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link HeaderEnricher}.
 *
 * @author Divyansh Kumar
 */
@ExtendWith(OutputCaptureExtension.class)
class HeaderEnricherTests {

	@Test
	void testMissingZeroIndexIsSkipped() {
		HeaderEnricher enricher = new HeaderEnricher(Map.of("1", Map.of("k", "'v'")), null);
		Message<String> input = MessageBuilder.withPayload("hello").build();

		Object result = enricher.apply(input);

		assertThat(result).isSameAs(input);
	}

	@SuppressWarnings("unchecked")
	@Test
	void testExpressionIsCachedAcrossMessages() {
		HeaderEnricher enricher = new HeaderEnricher(Map.of("0", Map.of("enriched", "'ok'")), null);

		Message<?> first = (Message<?>) enricher.apply(MessageBuilder.withPayload("a").build());
		Map<String, Expression> cache = (Map<String, Expression>) ReflectionTestUtils.getField(enricher,
				"expressionCache");
		assertThat(cache).containsOnlyKeys("'ok'");
		Expression firstParsed = cache.get("'ok'");

		Message<?> second = (Message<?>) enricher.apply(MessageBuilder.withPayload("b").build());
		assertThat(first.getHeaders().get("enriched")).isEqualTo("ok");
		assertThat(second.getHeaders().get("enriched")).isEqualTo("ok");
		assertThat(cache.get("'ok'")).isSameAs(firstParsed);
	}

	@Test
	void testEvaluationFailureDoesNotLogMessageContent(CapturedOutput output) {
		Logger logger = (Logger) LoggerFactory.getLogger(HeaderEnricher.class);
		Level previousLevel = logger.getLevel();
		logger.setLevel(Level.DEBUG);
		try {
			HeaderEnricher enricher = new HeaderEnricher(Map.of("0", Map.of("broken", "headers['missing'].value")),
					null);
			Message<String> input = MessageBuilder.withPayload("secret-body")
				.setHeader("Authorization", "Bearer top-secret")
				.build();

			enricher.apply(input);

			assertThat(output.getOut()).contains("Failed while evaluating expression");
			assertThat(output.getOut()).doesNotContain("secret-body");
			assertThat(output.getOut()).doesNotContain("Bearer top-secret");
		}
		finally {
			logger.setLevel(previousLevel);
		}
	}

}
