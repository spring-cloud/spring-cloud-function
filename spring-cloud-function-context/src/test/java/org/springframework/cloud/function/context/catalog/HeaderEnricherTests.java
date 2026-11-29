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
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link HeaderEnricher}.
 *
 * @author Oleg Zhurakousky
 */
public class HeaderEnricherTests {

	@Test
	public void mappingsWithoutTheFirstIndexLeaveTheMessageUntouched() {
		HeaderEnricher enricher = new HeaderEnricher(Map.of("1", Map.of("key", "'value'")), null);
		Message<String> message = MessageBuilder.withPayload("x").build();
		assertThat(enricher.apply(message)).isSameAs(message);
	}

	@Test
	public void expressionsAreEvaluatedAndParsedOnlyOnce() {
		HeaderEnricher enricher = new HeaderEnricher(Map.of("0", Map.of("key", "headers['a'] + '-' + payload")), null);
		for (int i = 0; i < 3; i++) {
			Message<?> result = (Message<?>) enricher.apply(MessageBuilder.withPayload("p" + i).setHeader("a", "A").build());
			assertThat(result.getHeaders().get("key")).isEqualTo("A-p" + i);
		}
		assertThat(enricher.parsedExpressionCount()).isEqualTo(1);
	}

	@Test
	public void failingExpressionDoesNotLogTheMessageContent() {
		Logger logger = (Logger) LoggerFactory.getLogger(HeaderEnricher.class);
		Level original = logger.getLevel();
		ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		logger.setLevel(Level.DEBUG);
		try {
			HeaderEnricher enricher = new HeaderEnricher(Map.of("0", Map.of("key", "headers['a'].nosuch()")), null);
			Message<String> message = MessageBuilder.withPayload("payload-secret")
				.setHeader("Authorization", "Bearer header-secret").build();
			assertThat(enricher.apply(message)).isInstanceOf(Message.class);
			assertThat(appender.list).isNotEmpty();
			assertThat(appender.list.stream().map(ILoggingEvent::getFormattedMessage))
				.noneMatch(m -> m.contains("payload-secret") || m.contains("header-secret"));
		}
		finally {
			logger.detachAppender(appender);
			logger.setLevel(original);
		}
	}

}
