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
import java.util.Map;
import java.util.function.Supplier;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import org.springframework.cloud.function.json.GsonMapper;
import org.springframework.core.ResolvableType;
import org.springframework.kafka.support.KafkaNull;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.converter.ByteArrayMessageConverter;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.util.MimeTypeUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pins the conversion behavior of {@link SmartCompositeMessageConverter}.
 */
public class SmartCompositeMessageConverterBehaviorTests {

	private final SmartCompositeMessageConverter converter = new SmartCompositeMessageConverter(List.of(
			new JsonMessageConverter(new GsonMapper(new Gson())), new ByteArrayMessageConverter(),
			new StringMessageConverter()));

	private static MessageHeaders headers(String contentType) {
		return new MessageHeaders(Map.of(MessageHeaders.CONTENT_TYPE, contentType));
	}

	private static Message<?> bytes(String value, String contentType) {
		return MessageBuilder.withPayload(value.getBytes(StandardCharsets.UTF_8))
				.setHeader(MessageHeaders.CONTENT_TYPE, contentType).build();
	}

	@Test
	public void payloadAlreadyOfTargetTypeIsReturnedAsIs() {
		Message<String> message = MessageBuilder.withPayload("hello").build();

		assertThat(this.converter.fromMessage(message, String.class)).isSameAs(message.getPayload());
		assertThat(this.converter.fromMessage(message, String.class, null)).isSameAs(message.getPayload());
	}

	@Test
	public void bytesAreConvertedToTheTargetType() {
		assertThat(this.converter.fromMessage(bytes("hello", MimeTypeUtils.TEXT_PLAIN_VALUE), String.class))
				.isEqualTo("hello");
		assertThat(this.converter.fromMessage(bytes("{\"a\":1}", MimeTypeUtils.APPLICATION_JSON_VALUE), Map.class))
				.isInstanceOf(Map.class);
		assertThat(this.converter.fromMessage(bytes("hello", MimeTypeUtils.TEXT_PLAIN_VALUE), String.class, null))
				.isEqualTo("hello");
	}

	@Test
	public void iterablePayloadWithHintIsConvertedElementByElement() {
		Message<?> message = MessageBuilder.withPayload(List.of("{\"a\":1}", "{\"b\":2}"))
				.setHeader(MessageHeaders.CONTENT_TYPE, MimeTypeUtils.APPLICATION_JSON_VALUE).build();
		Object hint = ResolvableType.forClassWithGenerics(List.class, Map.class).getType();

		Object result = this.converter.fromMessage(message, List.class, hint);

		assertThat(result).asList().hasSize(2).allSatisfy(item -> assertThat(item).isInstanceOf(Map.class));
	}

	@Test
	public void kafkaNullElementOfIterablePayloadBecomesNull() {
		Message<?> message = MessageBuilder.withPayload(List.of("{\"a\":1}", KafkaNull.INSTANCE))
				.setHeader(MessageHeaders.CONTENT_TYPE, MimeTypeUtils.APPLICATION_JSON_VALUE).build();
		Object hint = ResolvableType.forClassWithGenerics(List.class, Map.class).getType();

		Object result = this.converter.fromMessage(message, List.class, hint);

		assertThat((List<?>) result).hasSize(2);
		assertThat(((List<?>) result).get(0)).isInstanceOf(Map.class);
		assertThat(((List<?>) result).get(1)).isNull();
	}

	@Test
	public void unconvertibleElementIsSkippedUnlessAHelperFails() {
		MessageConverter nothing = new MessageConverter() {
			@Override
			public Object fromMessage(Message<?> message, Class<?> targetClass) {
				return null;
			}

			@Override
			public Message<?> toMessage(Object payload, MessageHeaders headers) {
				return null;
			}
		};
		Message<?> message = MessageBuilder.withPayload(List.of("x", "y")).build();
		Object hint = ResolvableType.forClassWithGenerics(List.class, Integer.class).getType();

		assertThat((List<?>) new SmartCompositeMessageConverter(List.of(nothing)).fromMessage(message, List.class, hint))
				.isEmpty();

		MessageConverterHelper failing = new MessageConverterHelper() {
			@Override
			public boolean shouldFailIfCantConvert(Message<?> message) {
				return true;
			}
		};
		Supplier<java.util.Collection<MessageConverterHelper>> helpers = () -> List.of(failing);
		assertThatThrownBy(() -> new SmartCompositeMessageConverter(List.of(nothing), helpers)
				.fromMessage(message, List.class, hint)).isInstanceOf(MessageConversionException.class);
	}

	@Test
	public void failingConverterIsSkippedAndTheNextOneIsTried() {
		MessageConverter broken = new MessageConverter() {
			@Override
			public Object fromMessage(Message<?> message, Class<?> targetClass) {
				throw new IllegalStateException("broken");
			}

			@Override
			public Message<?> toMessage(Object payload, MessageHeaders headers) {
				return null;
			}
		};
		SmartCompositeMessageConverter composite = new SmartCompositeMessageConverter(
				List.of(broken, new StringMessageConverter()));

		assertThat(composite.fromMessage(bytes("hello", MimeTypeUtils.TEXT_PLAIN_VALUE), String.class))
				.isEqualTo("hello");
	}

	@Test
	public void toMessageUsesTheConcreteContentTypeOfTheHeaders() {
		Message<?> result = this.converter.toMessage("hello", headers(MimeTypeUtils.TEXT_PLAIN_VALUE));
		Message<?> withHint = this.converter.toMessage("hello", headers(MimeTypeUtils.TEXT_PLAIN_VALUE), String.class);

		assertThat(result).isNotNull();
		assertThat(withHint).isNotNull();
		assertThat(result.getHeaders().get(MessageHeaders.CONTENT_TYPE).toString()).isEqualTo("text/plain");
		assertThat(withHint.getHeaders().get(MessageHeaders.CONTENT_TYPE).toString()).isEqualTo("text/plain");
	}

	@Test
	public void toMessageResolvesWildcardContentTypesToACompatibleSupportedType() {
		Message<?> result = this.converter.toMessage(Map.of("a", 1), headers("application/*"));
		Message<?> withHint = this.converter.toMessage(Map.of("a", 1), headers("application/*"), Map.class);

		assertThat(result).isNotNull();
		assertThat(withHint).isNotNull();
		assertThat(result.getHeaders().get(MessageHeaders.CONTENT_TYPE).toString()).isEqualTo("application/json");
		assertThat(withHint.getHeaders().get(MessageHeaders.CONTENT_TYPE).toString()).isEqualTo("application/json");
	}

	@Test
	public void toMessageWithoutContentTypeReturnsNull() {
		assertThat(this.converter.toMessage("hello", new MessageHeaders(Map.of()))).isNull();
	}

	@Test
	public void toMessageWithMultipleContentTypesTriesThemInOrder() {
		Message<?> result = this.converter.toMessage("hello", headers("image/png,text/plain"));

		assertThat(result).isNotNull();
		assertThat(result.getHeaders().get(MessageHeaders.CONTENT_TYPE).toString()).isEqualTo("text/plain");
	}

	@Test
	public void incompatibleWildcardIsOnlyResolvedWhenAHintIsGiven() {
		assertThat(this.converter.toMessage(Map.of("a", 1), headers("image/*"))).isNull();
		assertThat(this.converter.toMessage(Map.of("a", 1), headers("image/*"), Map.class)).isNotNull();
	}

}
