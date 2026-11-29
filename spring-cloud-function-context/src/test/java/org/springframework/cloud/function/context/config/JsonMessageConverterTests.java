/*
 * Copyright 2023-present the original author or authors.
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
import java.util.Map;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cloud.function.json.JacksonMapper;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.util.MimeTypeUtils;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;

/**
 *
 * @author Oleg Zhurakousky
 *
 */
@ExtendWith(OutputCaptureExtension.class)
public class JsonMessageConverterTests {

	private final Logger converterLogger = (Logger) LoggerFactory.getLogger(JsonMessageConverter.class);

	private Level originalLevel;

	@BeforeEach
	public void enableDebugLogging() {
		this.originalLevel = this.converterLogger.getLevel();
		this.converterLogger.setLevel(Level.DEBUG);
	}

	@AfterEach
	public void restoreLogging() {
		this.converterLogger.setLevel(this.originalLevel);
	}

	@Test
	public void testTypeInference() {
		JsonMessageConverter converter = new JsonMessageConverter(new JacksonMapper(new ObjectMapper()));
		System.out.println(Person.class.getName());
		Message<String> message = MessageBuilder.withPayload("{\"name\":\"bill\"}").build();
		assertThat(converter.canConvertFrom(message, Person.class)).isTrue();
		assertThat(converter.canConvertFrom(message, Object.class)).isFalse();
		assertThat(converter.canConvertFrom(message, null)).isFalse();

		message = MessageBuilder.withPayload("{\"name\":\"bill\"}").setHeader(MessageHeaders.CONTENT_TYPE, MimeTypeUtils.APPLICATION_JSON).build();
		assertThat(converter.canConvertFrom(message, Person.class)).isTrue();
		assertThat(converter.canConvertFrom(message, Object.class)).isFalse();
		assertThat(converter.canConvertFrom(message, null)).isFalse();
		assertThat(converter.convertFromInternal(message, Person.class, null)).isInstanceOf(Person.class);

		message = MessageBuilder.withPayload("{\"name\":\"bill\"}")
				.setHeader(MessageHeaders.CONTENT_TYPE, MimeTypeUtils.APPLICATION_JSON.toString() + ";type=" + Person.class.getName()).build();
		assertThat(converter.canConvertFrom(message, Object.class)).isTrue();
		assertThat(converter.canConvertFrom(message, null)).isTrue();
		assertThat(converter.convertFromInternal(message, Person.class, null)).isInstanceOf(Person.class);
		assertThat(converter.convertFromInternal(message, Object.class, null)).isInstanceOf(Person.class);
		assertThat(converter.convertFromInternal(message, null, null)).isInstanceOf(Person.class);
	}

	@Test
	public void failedConversionOfByteArrayWithoutTargetClassReturnsNull() {
		JsonMessageConverter converter = new JsonMessageConverter(new JacksonMapper(new ObjectMapper()));
		Message<byte[]> message = MessageBuilder.withPayload("not json".getBytes(StandardCharsets.UTF_8))
				.setHeader(MessageHeaders.CONTENT_TYPE, MimeTypeUtils.APPLICATION_JSON.toString() + ";type=" + Person.class.getName()).build();
		assertThat(converter.canConvertFrom(message, null)).isTrue();
		assertThat(converter.convertFromInternal(message, null, null)).isNull();
	}

	@Test
	public void failedConversionOfByteArrayToStringReturnsPayloadAsString() {
		JsonMessageConverter converter = new JsonMessageConverter(new JacksonMapper(new ObjectMapper()));
		Message<byte[]> message = MessageBuilder.withPayload("not json".getBytes(StandardCharsets.UTF_8))
				.setHeader(MessageHeaders.CONTENT_TYPE, MimeTypeUtils.APPLICATION_JSON).build();
		assertThat(converter.convertFromInternal(message, String.class, null)).isEqualTo("not json");
	}

	@Test
	public void failedConversionDoesNotLogPayload(CapturedOutput output) {
		JsonMessageConverter converter = new JsonMessageConverter(new JacksonMapper(new ObjectMapper()));
		Message<byte[]> message = MessageBuilder.withPayload("{\"name\":\"top-secret-value\"".getBytes(StandardCharsets.UTF_8))
				.setHeader(MessageHeaders.CONTENT_TYPE, MimeTypeUtils.APPLICATION_JSON).build();
		assertThat(converter.convertFromInternal(message, Person.class, null)).isNull();
		assertThat(output).contains("Failed to convert payload of type [B to: " + Person.class);
		assertThat(output).doesNotContain("top-secret-value");
	}

	@Test
	public void typeNotInAllowListIsIgnoredWithDebugMessage(CapturedOutput output) {
		JsonMessageConverter converter = new JsonMessageConverter(new JacksonMapper(new ObjectMapper()));
		Message<String> message = MessageBuilder.withPayload("{\"name\":\"bill\"}")
				.setHeader(MessageHeaders.CONTENT_TYPE, MimeTypeUtils.APPLICATION_JSON.toString() + ";type=com.example.NotAllowed").build();
		assertThat(converter.convertFromInternal(message, null, null)).isEqualTo("{\"name\":\"bill\"}");
		assertThat(output).contains("Ignoring type `com.example.NotAllowed`")
				.contains("META-INF/deserializable.types");
	}

	@Test
	public void deeplyNestedJsonIsRejected() {
		JsonMessageConverter converter = new JsonMessageConverter(new JacksonMapper(new ObjectMapper()));
		String json = "{\"a\":".repeat(5000) + "1" + "}".repeat(5000);
		Message<String> message = MessageBuilder.withPayload(json)
				.setHeader(MessageHeaders.CONTENT_TYPE, MimeTypeUtils.APPLICATION_JSON).build();
		assertThatNoException().isThrownBy(() -> assertThat(converter.convertFromInternal(message, Map.class, null)).isNull());
	}

	public static class Person {
		private String name;

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}
}
