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

import java.nio.charset.StandardCharsets;
import java.util.List;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import org.springframework.cloud.function.context.config.JsonMessageConverterTests.Person;
import org.springframework.cloud.function.json.JacksonMapper;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.support.MessageBuilder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for the handling of unexpected input by {@link JsonMessageConverter}.
 *
 * @author Oleg Zhurakousky
 */
public class JsonMessageConverterRobustnessTests {

	private final Logger logger = (Logger) LoggerFactory.getLogger(JsonMessageConverter.class);

	private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

	private Level originalLevel;

	@BeforeEach
	void attach() {
		this.originalLevel = this.logger.getLevel();
		this.logger.setLevel(Level.DEBUG);
		this.appender.start();
		this.logger.addAppender(this.appender);
	}

	@AfterEach
	void detach() {
		this.logger.detachAppender(this.appender);
		this.logger.setLevel(this.originalLevel);
	}

	private JsonMessageConverter converter() {
		return new JsonMessageConverter(new JacksonMapper(new ObjectMapper()));
	}

	private static Message<byte[]> typed(String body, String type) {
		return MessageBuilder.withPayload(body.getBytes(StandardCharsets.UTF_8))
			.setHeader(MessageHeaders.CONTENT_TYPE, "application/json;type=" + type).build();
	}

	@Test
	public void failedConversionWithoutTargetClassReturnsNull() {
		assertThat(converter().convertFromInternal(typed("not json", Person.class.getName()), null, null)).isNull();
		assertThat(converter().convertFromInternal(typed("not json", Person.class.getName()), Object.class, null))
			.isNull();
	}

	@Test
	public void failedConversionDoesNotLogThePayload() {
		String secret = "s3cr3t-token-value";
		assertThat(converter().convertFromInternal(typed("{\"name\": " + secret, Person.class.getName()),
				Person.class, null)).isNull();
		List<String> messages = this.appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
		assertThat(messages).isNotEmpty().noneMatch(m -> m.contains(secret));
	}

	@Test
	public void typeThatIsNotOnTheAllowListIsNotLoadedAndTheReasonIsLogged() {
		String type = "java.lang.ProcessBuilder";
		Message<byte[]> message = typed("{\"a\":1}", type);
		assertThat(converter().convertFromInternal(message, Object.class, null)).isSameAs(message.getPayload());
		assertThat(this.appender.list.stream().map(ILoggingEvent::getFormattedMessage))
			.anyMatch(m -> m.contains(type) && m.contains("allow"));
	}

	@Test
	public void deeplyNestedJsonIsRejectedInsteadOfExhaustingTheStack() {
		String nested = "[".repeat(200_000) + "]".repeat(200_000);
		Message<byte[]> message = MessageBuilder.withPayload(nested.getBytes(StandardCharsets.UTF_8))
			.setHeader(MessageHeaders.CONTENT_TYPE, "application/json").build();
		assertThat(converter().convertFromInternal(message, Object.class, null)).isNotNull();
		assertThat(converter().convertFromInternal(message, List.class, null)).isNull();
	}

}
