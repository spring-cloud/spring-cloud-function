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

package org.springframework.cloud.function.cloudevent;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.springframework.cloud.function.context.FunctionRegistration;
import org.springframework.cloud.function.context.message.MessageUtils;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.messaging.Message;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.messaging.support.MessageBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * Tests for the handling of unexpected (untrusted) header values by the Cloud Events helpers.
 *
 * @author Oleg Zhurakousky
 */
public class CloudEventUntrustedInputTests {

	private static MessageBuilder<String> binary() {
		return MessageBuilder.withPayload("{\"a\":1}")
			.setHeader("ce-id", "1")
			.setHeader("ce-specversion", "1.0")
			.setHeader("ce-type", "t")
			.setHeader("ce-source", "https://foo.bar");
	}

	@Test
	public void attributesOfUnexpectedTypesAreReadAsStrings() {
		Message<String> message = binary()
			.setHeader("ce-id", 123)
			.setHeader("ce-specversion", 1.0)
			.setHeader("ce-type", new StringBuilder("tt"))
			.setHeader("ce-subject", 7L)
			.build();
		assertThat(CloudEventMessageUtils.getId(message)).isEqualTo("123");
		assertThat(CloudEventMessageUtils.getSpecVersion(message)).isEqualTo("1.0");
		assertThat(CloudEventMessageUtils.getType(message)).isEqualTo("tt");
		assertThat(CloudEventMessageUtils.getSubject(message)).isEqualTo("7");
	}

	@Test
	public void byteArrayAndTypedValuesAreAcceptedForUriAndTime() {
		Message<String> message = binary()
			.setHeader("ce-source", "https://foo.bar/x".getBytes(StandardCharsets.UTF_8))
			.setHeader("ce-dataschema", URI.create("https://schema/1"))
			.setHeader("ce-time", "2026-11-29T10:15:30+01:00".getBytes(StandardCharsets.UTF_8))
			.build();
		assertThat(CloudEventMessageUtils.getSource(message)).isEqualTo(URI.create("https://foo.bar/x"));
		assertThat(CloudEventMessageUtils.getDataSchema(message)).isEqualTo(URI.create("https://schema/1"));
		assertThat(CloudEventMessageUtils.getTime(message)).isEqualTo(OffsetDateTime.parse("2026-11-29T10:15:30+01:00"));

		OffsetDateTime time = OffsetDateTime.parse("2026-01-01T00:00:00Z");
		assertThat(CloudEventMessageUtils.getTime(binary().setHeader("ce-time", time).build())).isEqualTo(time);
		assertThat(CloudEventMessageUtils.getSource(binary().setHeader("ce-source", 42).build()))
			.isEqualTo(URI.create("42"));
	}

	@Test
	public void malformedUriAndTimeFailWithAClearIllegalArgumentException() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> CloudEventMessageUtils.getSource(binary().setHeader("ce-source", "not a uri").build()))
			.withMessageContaining("source");
		assertThatIllegalArgumentException()
			.isThrownBy(() -> CloudEventMessageUtils.getDataSchema(binary().setHeader("ce-dataschema", "a b").build()))
			.withMessageContaining("dataschema");
		assertThatIllegalArgumentException()
			.isThrownBy(() -> CloudEventMessageUtils.getTime(binary().setHeader("ce-time", "yesterday").build()))
			.withMessageContaining("time");
	}

	@Test
	public void specVersionOfUnexpectedTypeDoesNotBreakPrefixDetection() {
		Message<String> message = MessageBuilder.withPayload("x").setHeader("ce-specversion", 1.0)
			.setHeader("ce-type", "t").setHeader("ce-source", "s").build();
		assertThat(CloudEventMessageUtils.determinePrefixToUse(message.getHeaders(), true)).isEqualTo("ce-");
		Message<String> http = MessageBuilder.fromMessage(message).setHeader(MessageUtils.TARGET_PROTOCOL, "http").build();
		assertThat(CloudEventMessageUtils.determinePrefixToUse(http.getHeaders(), true)).isEqualTo("ce-");
	}

	@Test
	public void binaryDataContentTypeHeaderIsUsedWhenItIsAByteArray() {
		Message<String> message = binary()
			.setHeader("ce-datacontenttype", "application/json".getBytes(StandardCharsets.UTF_8)).build();
		Message<?> canonical = CloudEventMessageUtils.toCanonical(message, (MessageConverter) null);
		assertThat(canonical.getHeaders().get(org.springframework.messaging.MessageHeaders.CONTENT_TYPE).toString())
			.isEqualTo("application/json");
	}

	@Test
	public void structuredEventWithUnparsableBodyIsLeftUntouched() {
		Message<String> message = MessageBuilder.withPayload("not json")
			.setHeader("contentType", "application/cloudevents+json").build();
		MessageConverter nothing = new MessageConverter() {
			@Override
			public Object fromMessage(Message<?> m, Class<?> targetClass) {
				return null;
			}

			@Override
			public Message<?> toMessage(Object payload, org.springframework.messaging.MessageHeaders headers) {
				return null;
			}
		};
		Message<?> result = CloudEventMessageUtils.toCanonical(message, nothing);
		assertThat(result.getPayload()).isEqualTo("not json");
	}

	@Test
	public void postProcessResultToleratesNullResultAndNullInput() {
		CloudEventsFunctionInvocationHelper helper = new CloudEventsFunctionInvocationHelper(null);
		helper.setApplicationContext(new StaticApplicationContext());
		assertThat(helper.postProcessResult(null, binary().build())).isNull();
	}

	@Test
	public void applicationNameIsEncodedIntoTheSourceUri() {
		StaticApplicationContext context = new StaticApplicationContext();
		context.getEnvironment().getPropertySources().addFirst(
			new org.springframework.core.env.MapPropertySource("t",
				java.util.Map.of("spring.application.name", "my app/ü")));
		CloudEventsFunctionInvocationHelper helper = new CloudEventsFunctionInvocationHelper(null);
		helper.setApplicationContext(context);
		Message<String> input = binary().setHeader(MessageUtils.TARGET_PROTOCOL, "http").build();
		Message<?> result = (Message<?>) helper.postProcessResult("hello", input);
		URI source = CloudEventMessageUtils.getSource(result);
		assertThat(source.toString()).startsWith("http://spring.io/my%20app");
	}

	@Test
	public void preProcessInputKeepsTheMessageWhenCanonicalizationFails() {
		CloudEventsFunctionInvocationHelper helper = new CloudEventsFunctionInvocationHelper(null);
		Message<String> message = MessageBuilder.withPayload("x")
			.setHeader("contentType", "application/cloudevents+json").build();
		assertThat(helper.preProcessInput(message, (MessageConverter) null)).isSameAs(message);
	}

	@Test
	public void publicConstantsAreFinal() throws Exception {
		for (Class<?> type : List.of(CloudEventMessageUtils.class, MessageUtils.class, FunctionRegistration.class,
				CloudEventMessageUtils.Protocols.class)) {
			for (Field field : type.getDeclaredFields()) {
				if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class
						|| field.getType() == org.springframework.util.MimeType.class
						&& Modifier.isStatic(field.getModifiers())) {
					assertThat(Modifier.isFinal(field.getModifiers()))
						.as(type.getSimpleName() + "." + field.getName()).isTrue();
				}
			}
		}
	}

}
