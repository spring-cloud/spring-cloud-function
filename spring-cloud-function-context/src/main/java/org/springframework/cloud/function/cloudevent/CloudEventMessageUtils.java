/*
 * Copyright 2020-present the original author or authors.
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

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.cloud.function.context.message.MessageUtils;
import org.springframework.cloud.function.context.message.MessageUtils.MessageStructureWithCaseInsensitiveHeaderKeys;
import org.springframework.lang.Nullable;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.converter.ContentTypeResolver;
import org.springframework.messaging.converter.DefaultContentTypeResolver;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;
import org.springframework.util.ObjectUtils;
import org.springframework.util.StringUtils;

/**
 * Miscellaneous utility methods to assist with representing Cloud Event as Spring
 * {@link Message}. <br>
 * Primarily intended for the internal use within Spring-based frameworks and
 * integrations.
 *
 * @author Oleg Zhurakousky
 * @author Dave Syer
 * @author Chris Bono
 * @since 3.1
 */
public final class CloudEventMessageUtils {

	private static final ContentTypeResolver contentTypeResolver = new DefaultContentTypeResolver() {

		@Override
		public MimeType resolve(@Nullable MessageHeaders headers) {
			if (headers.containsKey("content-type")) { // this is temporary workaround for RSocket
				return MimeType.valueOf(headers.get("content-type").toString());
			}
			return super.resolve(headers);
		}

	};

	private CloudEventMessageUtils() {
	}

	//=========== INTERNAL USE ONLY ==
	static final String _DATA = "data";

	static final String _ID = "id";

	static final String _SOURCE = "source";

	static final String _SPECVERSION = "specversion";

	static final String _TYPE = "type";

	static final String _DATACONTENTTYPE = "datacontenttype";

	static final String _DATASCHEMA = "dataschema";

	static final String _SCHEMAURL = "schemaurl";

	static final String _SUBJECT = "subject";

	static final String _TIME = "time";
	// ================================

	/**
	 * String value of 'cloudevent'. Typically used as {@link MessageUtils#MESSAGE_TYPE}
	 */
	public static final String CLOUDEVENT_VALUE = "cloudevent";

	/**
	 * String value of 'application/cloudevents' mime type.
	 */
	public static final String APPLICATION_CLOUDEVENTS_VALUE = "application/cloudevents";

	/**
	 * {@link MimeType} instance representing 'application/cloudevents' mime type.
	 */
	public static final MimeType APPLICATION_CLOUDEVENTS = MimeTypeUtils.parseMimeType(APPLICATION_CLOUDEVENTS_VALUE);

	/**
	 * Prefix for attributes.
	 */
	public static final String DEFAULT_ATTR_PREFIX = "ce-";

	/**
	 * AMQP attributes prefix.
	 */
	public static final String AMQP_ATTR_PREFIX = "cloudEvents:";

	/**
	 * Prefix for attributes.
	 */
	public static final String KAFKA_ATTR_PREFIX = "ce_";

	/**
	 * Value for 'data' attribute.
	 */
	public static final String DATA = DEFAULT_ATTR_PREFIX + _DATA;

	/**
	 * Value for 'id' attribute.
	 */
	public static final String ID = DEFAULT_ATTR_PREFIX + _ID;

	/**
	 * Value for 'source' attribute.
	 */
	public static final String SOURCE = DEFAULT_ATTR_PREFIX + _SOURCE;

	/**
	 * Value for 'specversion' attribute.
	 */
	public static final String SPECVERSION = DEFAULT_ATTR_PREFIX + _SPECVERSION;

	/**
	 * Value for 'type' attribute.
	 */
	public static final String TYPE = DEFAULT_ATTR_PREFIX + _TYPE;

	/**
	 * Value for 'datacontenttype' attribute.
	 */
	public static final String DATACONTENTTYPE = DEFAULT_ATTR_PREFIX + _DATACONTENTTYPE;

	/**
	 * Value for 'dataschema' attribute.
	 */
	public static final String DATASCHEMA = DEFAULT_ATTR_PREFIX + _DATASCHEMA;

	/**
	 * V03 name for 'dataschema' attribute.
	 */
	public static final String SCHEMAURL = DEFAULT_ATTR_PREFIX + _SCHEMAURL;

	/**
	 * Value for 'subject' attribute.
	 */
	public static final String SUBJECT = DEFAULT_ATTR_PREFIX + _SUBJECT;

	/**
	 * Value for 'time' attribute.
	 */
	public static final String TIME = DEFAULT_ATTR_PREFIX + _TIME;


	public static String getId(Message<?> message) {
		String prefix = determinePrefixToUse(message.getHeaders());
		return asString(message.getHeaders().get(prefix + MessageHeaders.ID));
	}

	public static URI getSource(Message<?> message) {
		String prefix = determinePrefixToUse(message.getHeaders());
		return safeGetURI(message.getHeaders(), prefix + _SOURCE);
	}

	public static String getSpecVersion(Message<?> message) {
		String prefix = determinePrefixToUse(message.getHeaders());
		return asString(message.getHeaders().get(prefix + _SPECVERSION));
	}

	public static String getType(Message<?> message) {
		String prefix = determinePrefixToUse(message.getHeaders());
		return asString(message.getHeaders().get(prefix + _TYPE));
	}

	public static String getDataContentType(Message<?> message) {
		String prefix = determinePrefixToUse(message.getHeaders());
		Object value = message.getHeaders().get(prefix + _DATACONTENTTYPE);
		if (value == null && isCloudEvent(message)) {
			value = message.getHeaders().get("content-type");
			if (value == null) {
				value = message.getHeaders().get(MessageHeaders.CONTENT_TYPE);
			}
		}
		if (value instanceof byte[] v) {
			value = toString(v);
		}
		return !ObjectUtils.isEmpty(value) ? value.toString() : null;
	}

	public static URI getDataSchema(Message<?> message) {
		String prefix = determinePrefixToUse(message.getHeaders());
		return safeGetURI(message.getHeaders(), prefix + _DATASCHEMA);
	}

	public static String getSubject(Message<?> message) {
		String prefix = determinePrefixToUse(message.getHeaders());
		return asString(message.getHeaders().get(prefix + _SUBJECT));
	}

	public static OffsetDateTime getTime(Message<?> message) {
		String prefix = determinePrefixToUse(message.getHeaders());
		Object time = message.getHeaders().get(prefix + _TIME);
		if (time instanceof OffsetDateTime offsetDateTime) {
			return offsetDateTime;
		}
		String value = asString(time);
		if (value == null) {
			return null;
		}
		try {
			return OffsetDateTime.parse(value);
		}
		catch (DateTimeParseException ex) {
			throw new IllegalArgumentException("Invalid value of the Cloud Event attribute '" + _TIME
					+ "': it must be a RFC 3339 timestamp", ex);
		}
	}

	@SuppressWarnings("unchecked")
	public static <T> T getData(Message<?> message) {
		return (T) message.getPayload();
	}

	public static Map<String, Object> getAttributes(Message<?> message) {
		return message.getHeaders().entrySet().stream()
				.filter(e -> isAttribute(e.getKey()))
				.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}

	/**
	 * This method does several things.
	 * First it canonicalizes Cloud Events attributes ensuring that they are all prefixed
	 * with 'ce-' prefix regardless where they came from.
	 * It also transforms structured-mode Cloud Event to binary-mode and then canonicalizes attributes
	 * as well as described in the previous sentence.
	 */
	@SuppressWarnings("unchecked")
	static Message<?> toCanonical(Message<?> inputMessage, MessageConverter messageConverter) {
		inputMessage = canonicalizeHeadersWithPossibleCopy(inputMessage);
		Map<String, Object> headers = new HashMap<>(inputMessage.getHeaders());

		boolean isCloudEvent = isCloudEvent(inputMessage);
		if (isCloudEvent && headers.containsKey("content-type")) {
			inputMessage = MessageBuilder.fromMessage(inputMessage).setHeader(MessageHeaders.CONTENT_TYPE, headers.get("content-type")).build();
		}
		MimeType contentType = contentTypeResolver.resolve(inputMessage.getHeaders());
		String inputContentType = asString(inputMessage.getHeaders().get(DATACONTENTTYPE));
		// first check the obvious and see if content-type is `cloudevents`
		if (!isCloudEvent && contentType != null) {
			// structured-mode

			if (contentType.getType().equals(APPLICATION_CLOUDEVENTS.getType()) && contentType
					.getSubtype().startsWith(APPLICATION_CLOUDEVENTS.getSubtype())) {

				String dataContentType = StringUtils.hasText(inputContentType) ? inputContentType
						: MimeTypeUtils.APPLICATION_JSON_VALUE;

				String suffix = contentType.getSubtypeSuffix() == null ? "json" : contentType.getSubtypeSuffix();
				MimeType cloudEventDeserializationContentType = MimeTypeUtils
						.parseMimeType(contentType.getType() + "/" + suffix);
				Message<?> cloudEventMessage = MessageBuilder.fromMessage(inputMessage)
						.setHeader(MessageHeaders.CONTENT_TYPE, cloudEventDeserializationContentType)
						.setHeader(DATACONTENTTYPE, dataContentType).build();
				Map<String, Object> structuredCloudEvent = (Map<String, Object>) messageConverter
						.fromMessage(cloudEventMessage, Map.class);
				if (structuredCloudEvent == null) {
					// the body is not a structured Cloud Event we can read, leave the message as is
					return inputMessage;
				}
				canonicalizeHeaders(structuredCloudEvent, true);
				return buildBinaryMessageFromStructuredMap(structuredCloudEvent,
						inputMessage.getHeaders(), dataContentType, messageConverter);
			}
		}
		else if (StringUtils.hasText(inputContentType)) {
			// binary-mode, but DATACONTENTTYPE was specified explicitly so we set it as CT to ensure proper message converters are used.
			return MessageBuilder.fromMessage(inputMessage).setHeader(MessageHeaders.CONTENT_TYPE, inputContentType)
					.build();
		}
		return inputMessage;
	}

	/**
	 * Attempts to {@link #canonicalizeHeaders canonicalize} the headers of a message.
	 * @param message the message
	 * @return a copy of the message with the canonicalized headers or the passed in unmodified message if no
	 * headers were canonicalized
	 */
	// VisibleForTesting
	static Message<?> canonicalizeHeadersWithPossibleCopy(Message<?> message) {
		Map<String, Object> headers = new HashMap<>(message.getHeaders());
		boolean headersModified = canonicalizeHeaders(headers, false);
		if (headersModified) {
			message = MessageBuilder.fromMessage(message)
					.removeHeaders("*")
					.copyHeaders(headers)
					.build();
		}
		return message;
	}

	/**
	 * Will canonicalize Cloud Event attributes (headers) by ensuring canonical
	 * prefix for all attributes and extensions regardless of where they came from.
	 * The canonical prefix is 'ce-'.
	 *
	 * So, for example 'ce_source' will become 'ce-source'.
	 * @param headers message headers
	 * @param structured boolean signifying that headers map represents structured Cloud Event
	 * at which point attributes without any prefix will still be treated as
	 * Cloud Event attributes.
	 * @return whether the headers were modified during the process
	 */
	private static boolean canonicalizeHeaders(Map<String, Object> headers, boolean structured) {
		boolean modified = false;
		String[] keys = headers.keySet().toArray(new String[] {});
		for (String key : keys) {
			if (key.startsWith(DEFAULT_ATTR_PREFIX)) {
				Object value = headers.remove(key);
				String newKey = DEFAULT_ATTR_PREFIX + key.substring(DEFAULT_ATTR_PREFIX.length());
				headers.put(newKey, value);
				modified |= (!Objects.equals(key, newKey));
			}
			else if (key.startsWith(KAFKA_ATTR_PREFIX)) {
				Object value = headers.remove(key);
				key = key.substring(KAFKA_ATTR_PREFIX.length());
				headers.put(DEFAULT_ATTR_PREFIX + key, value);
				modified = true;
			}
			else if (key.startsWith(AMQP_ATTR_PREFIX)) {
				Object value = headers.remove(key);
				key = key.substring(AMQP_ATTR_PREFIX.length());
				headers.put(DEFAULT_ATTR_PREFIX + key, value);
				modified = true;
			}
			else if (structured) {
				Object value = headers.remove(key);
				headers.put(DEFAULT_ATTR_PREFIX + key, value);
				modified = true;
			}
		}
		return modified;
	}

	/**
	 * Determines attribute prefix based on the presence of certain well defined headers.
	 * @param messageHeaders map of message headers
	 * @return prefix (e.g., 'ce_' or 'ce-' etc.)
	 */
	static String determinePrefixToUse(Map<String, Object> messageHeaders) {
		return determinePrefixToUse(messageHeaders, false);
	}

	static String extractTargetProtocol(Map<String, Object> messageHeaders) {
		String targetProtocol = resolveTargetProtocolHeader(messageHeaders);
		if (StringUtils.hasText(targetProtocol)) {
			return targetProtocol;
		}
		Iterator<String> keyIterator = messageHeaders.keySet().iterator();
		for (; keyIterator.hasNext();) {
			String key = keyIterator.next();
			if (key.startsWith("kafka_")) {
				return Protocols.KAFKA;
			}
			else if (key.startsWith("amqp")) {
				return Protocols.AMQP;
			}
		}
		return null;
	}

	private static String resolveTargetProtocolHeader(Map<String, Object> messageHeaders) {
		Object targetProtocol = messageHeaders.get(MessageUtils.TARGET_PROTOCOL);
		if (targetProtocol == null) {
			for (Map.Entry<String, Object> entry : messageHeaders.entrySet()) {
				if (MessageUtils.TARGET_PROTOCOL.equalsIgnoreCase(entry.getKey())) {
					targetProtocol = entry.getValue();
					break;
				}
			}
		}
		if (targetProtocol instanceof String protocol && StringUtils.hasText(protocol)) {
			return protocol.toLowerCase(Locale.ROOT);
		}
		return null;
	}

	static String determinePrefixToUse(Map<String, Object> messageHeaders, boolean strict) {
		String targetProtocol = extractTargetProtocol(messageHeaders);
		String prefix = determinePrefixToUse(targetProtocol);
		Object sv = messageHeaders.get(prefix + _SPECVERSION);
		String specVersion = "";
		if (sv != null) {
			specVersion = asString(sv);
		}
		if (StringUtils.hasText(prefix) && (strict || StringUtils.hasText(specVersion))) {
			return prefix;
		}
		else {
			for (String key : messageHeaders.keySet()) {
				if (key.startsWith(DEFAULT_ATTR_PREFIX)) {
					return DEFAULT_ATTR_PREFIX;
				}
				else if (key.startsWith(KAFKA_ATTR_PREFIX)) {
					return KAFKA_ATTR_PREFIX;
				}
				else if (key.startsWith(AMQP_ATTR_PREFIX)) {
					return AMQP_ATTR_PREFIX;
				}
			}
		}

		return DEFAULT_ATTR_PREFIX;
	}

	/**
	 * Determines attribute prefix based on the provided target protocol.
	 * @param targetProtocol target protocol (see {@link MessageUtils#TARGET_PROTOCOL}
	 * @return prefix (e.g., 'ce_' or 'ce-' etc.)
	 */
	static String determinePrefixToUse(String targetProtocol) {
		if (StringUtils.hasText(targetProtocol)) {
			if (Protocols.KAFKA.equals(targetProtocol)) {
				return CloudEventMessageUtils.KAFKA_ATTR_PREFIX;
			}
			else if (Protocols.AMQP.equals(targetProtocol)) {
				return CloudEventMessageUtils.AMQP_ATTR_PREFIX;
			}
			else if (Protocols.HTTP.equals(targetProtocol)) {
				return CloudEventMessageUtils.DEFAULT_ATTR_PREFIX;
			}
		}
		return "";
	}

	/**
	 * Will check for the existence of required attributes. Assumes attributes (headers)
	 * are in canonical form.
	 * @param message input {@link Message}
	 * @return true if this Message represents Cloud Event in binary-mode
	 */
	public static boolean isCloudEvent(Message<?> message) {
		MessageStructureWithCaseInsensitiveHeaderKeys _message = MessageUtils.toCaseInsensitiveHeadersStructure(message);
		return (_message.getHeaders().containsKey(SPECVERSION)
					&& _message.getHeaders().containsKey(TYPE)
					&& _message.getHeaders().containsKey(SOURCE))
				||
				(_message.getHeaders().containsKey(_SPECVERSION)
						&& _message.getHeaders().containsKey(_TYPE)
						&& _message.getHeaders().containsKey(_SOURCE))
				||
				(_message.getHeaders().containsKey(AMQP_ATTR_PREFIX + _SPECVERSION)
					&& _message.getHeaders().containsKey(AMQP_ATTR_PREFIX + _TYPE)
					&& _message.getHeaders().containsKey(AMQP_ATTR_PREFIX + _SOURCE))
				||
				(_message.getHeaders().containsKey(KAFKA_ATTR_PREFIX + _SPECVERSION)
					&& _message.getHeaders().containsKey(KAFKA_ATTR_PREFIX + _TYPE)
					&& _message.getHeaders().containsKey(KAFKA_ATTR_PREFIX + _SOURCE));
	}

	private static boolean isAttribute(String key) {
		return key.startsWith(DEFAULT_ATTR_PREFIX) || key.startsWith(AMQP_ATTR_PREFIX) || key.startsWith(KAFKA_ATTR_PREFIX);
	}

	private static Message<?> buildBinaryMessageFromStructuredMap(Map<String, Object> structuredCloudEvent,
			MessageHeaders originalHeaders, String dataContentType, MessageConverter messageConverter) {
		Object payload = structuredCloudEvent.remove(DATA);
		if (payload == null) {
			payload = Collections.emptyMap();
		}
		// The structured envelope was fully deserialized, so 'data' is now a Java object (e.g. a Map).
		// A binary-mode CloudEvent carries its data as serialized bytes, and downstream binary readers
		// (e.g. the CNCF CloudEventMessageConverter) only read byte[]/String payloads. Re-serialize the
		// data using the data content-type so the binary-mode message is well-formed.
		if (!(payload instanceof byte[]) && !(payload instanceof String) && StringUtils.hasText(dataContentType)) {
			Message<?> serializedData = messageConverter.toMessage(payload,
					new MessageHeaders(Collections.singletonMap(MessageHeaders.CONTENT_TYPE, dataContentType)));
			if (serializedData != null) {
				payload = serializedData.getPayload();
			}
		}

		CloudEventMessageBuilder<?> messageBuilder = CloudEventMessageBuilder
				.withData(payload)
				.copyHeaders(structuredCloudEvent);

		for (String key : originalHeaders.keySet()) {
			if (!MessageHeaders.ID.equals(key)) {
				messageBuilder.setHeader(key, originalHeaders.get(key));
			}
		}

		// The message has been transformed from structured-mode to binary-mode, so the content-type
		// must reflect the data content-type.
		if (StringUtils.hasText(dataContentType)) {
			messageBuilder.setHeader(MessageHeaders.CONTENT_TYPE, dataContentType);
		}

		return messageBuilder.build();
	}

	private static URI safeGetURI(Map<String, Object> map, String key) {
		Object value = map.get(key);
		if (value instanceof URI uri) {
			return uri;
		}
		String uri = asString(value);
		if (uri == null) {
			return null;
		}
		try {
			return URI.create(uri);
		}
		catch (IllegalArgumentException ex) {
			throw new IllegalArgumentException("Invalid value of the Cloud Event attribute '"
					+ key.substring(Math.max(key.lastIndexOf('-'), Math.max(key.lastIndexOf('_'), key.lastIndexOf(':'))) + 1)
					+ "': it must be a valid URI", ex);
		}
	}

	/**
	 * Header values come from the transport and are not necessarily strings.
	 */
	private static String asString(Object value) {
		if (value == null) {
			return null;
		}
		if (value instanceof byte[] bytes) {
			return toString(bytes);
		}
		return value.toString();
	}

	private static String toString(byte[] value) {
		return new String(value, StandardCharsets.UTF_8);
	}

	public static class Protocols {
		static final String AMQP = "amqp";
		static final String AVRO = "avro";
		static final String HTTP = "http";
		static final String JSON = "json";
		static final String KAFKA = "kafka";
	}

}
