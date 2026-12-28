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

package org.springframework.cloud.function.context.config;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Set;

import org.springframework.cloud.function.cloudevent.CloudEventMessageUtils;
import org.springframework.cloud.function.context.message.MessageUtils;
import org.springframework.cloud.function.json.JsonMapper;
import org.springframework.core.GenericTypeResolver;
import org.springframework.core.MethodParameter;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.lang.Nullable;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.converter.AbstractMessageConverter;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.util.ClassUtils;
import org.springframework.util.MimeType;
import org.springframework.util.StringUtils;

/**
 * Implementation of {@link MessageConverter} which uses Jackson or Gson libraries to do the
 * actual conversion via {@link JsonMapper} instance.
 *
 * @author Oleg Zhurakousky
 * @author Andrey Shlykov
 *
 * @since 3.0.4
 */
public class JsonMessageConverter extends AbstractMessageConverter {

	private final JsonMapper jsonMapper;

	private final Set<String> deserializableTypes = new LinkedHashSet<>();

	public JsonMessageConverter(JsonMapper jsonMapper) {
		this(jsonMapper, new MimeType("application", "json"), new MimeType(CloudEventMessageUtils.APPLICATION_CLOUDEVENTS.getType(),
				CloudEventMessageUtils.APPLICATION_CLOUDEVENTS.getSubtype() + "+json"));
	}

	public JsonMessageConverter(JsonMapper jsonMapper, MimeType... supportedMimeTypes) {
		super(supportedMimeTypes);
		this.jsonMapper = jsonMapper;
		Enumeration<URL> resources = null;
		try {
			resources = ClassUtils.getDefaultClassLoader().getResources("META-INF/deserializable.types");
		}
		catch (Exception e) {
			logger.warn("Failed to locate deserializable types resources", e);
		}
		while (resources != null && resources.hasMoreElements()) {
			URL url = resources.nextElement();
			try (BufferedReader reader = new BufferedReader(
					new InputStreamReader(url.openStream(), StandardCharsets.UTF_8))) {
				for (String line : reader.lines().toList()) {
					// need to split in case if delimited
					String[] keys = line.split(",");
					for (int i = 0; i < keys.length; i++) {
						if (StringUtils.hasText(keys[i])) {
							this.deserializableTypes.add(keys[i].trim());
						}
					}
				}
			}
			catch (Exception e) {
				logger.warn("Failed to load deserializable types from " + url, e);
			}
		}
	}

	@Override
	protected boolean supports(Class<?> clazz) {
		// should not be called, since we override canConvertFrom/canConvertTo instead
		throw new UnsupportedOperationException();
	}

	@Override
	protected boolean canConvertTo(Object payload, @Nullable MessageHeaders headers) {
		return supportsMimeType(headers);
	}

	@Override
	protected boolean canConvertFrom(Message<?> message, @Nullable Class<?> targetClass) {
		return supportsMimeType(message.getHeaders()) && this.canDiscoverConvertToType(message, targetClass);
	}

	private boolean canDiscoverConvertToType(Message<?> message, Class<?> targetClass) {
		if (targetClass == null || targetClass == Object.class) {
			MimeType mimeType = getMimeType(message.getHeaders());
			return mimeType != null && StringUtils.hasText(mimeType.getParameter("type"));
		}
		return true;
	}

	@Override
	protected Object convertFromInternal(Message<?> message, Class<?> targetClass, @Nullable Object conversionHint) {
		if (conversionHint instanceof ParameterizedTypeReference<?>) {
			conversionHint = ((ParameterizedTypeReference<?>) conversionHint).getType();
		}
		Type convertToType = this.getResolvedType(targetClass, conversionHint);
		if (convertToType == null || convertToType == Object.class) {
			MimeType mimeType = getMimeType(message.getHeaders());
			String type = mimeType != null ? mimeType.getParameter("type") : null;
			if (StringUtils.hasText(type) && this.deserializableTypes.contains(type)) {
				try {
					convertToType = this.loadClass(type);
				}
				catch (ClassNotFoundException | LinkageError e) {
					throw new IllegalArgumentException("Failed to load class `" + type + "` specified by the provided content-type: " + mimeType, e);
				}
			}
			else {
				if (StringUtils.hasText(type) && logger.isDebugEnabled()) {
					logger.debug("Ignoring the 'type' parameter '" + StringUtils.truncate(type, 100)
							+ "' of the content type since the type is not on the allow-list ('META-INF/deserializable.types') "
							+ "and the payload is passed on as is");
				}
				return message.getPayload();
			}
		}
		if (targetClass == byte[].class && message.getPayload() instanceof String) {
			return ((String) message.getPayload()).getBytes(StandardCharsets.UTF_8);
		}
		else {
			try {
				return this.jsonMapper.fromJson(message.getPayload(), convertToType);
			}
			catch (Exception e) {
				if (message.getPayload() instanceof byte[] && targetClass != null
						&& String.class.isAssignableFrom(targetClass)) {
					return new String((byte[]) message.getPayload(), StandardCharsets.UTF_8);
				}
				// the payload itself is not logged since it may hold sensitive data and be arbitrarily large
				String failure = "Failed to convert a payload of type " + message.getPayload().getClass().getName()
						+ " to: " + (targetClass != null ? targetClass : convertToType);
				CollectionLimitExceeded limitExceeded = findCollectionLimitExceeded(e);
				if (limitExceeded != null) {
					// valid JSON that is rejected by configuration, which the caller can not tell from the null result
					logger.warn(failure + ". " + limitExceeded.getOriginalMessage());
				}
				if (logger.isDebugEnabled()) {
					logger.debug(failure, e);
				}
			}
		}

		return null;
	}

	@Override
	protected Object convertToInternal(Object payload, @Nullable MessageHeaders headers,
			@Nullable Object conversionHint) {
		if (MessageUtils.isKafkaNull(payload)) {
			return payload;
		}
		return jsonMapper.toJson(payload);
	}

	private static @Nullable CollectionLimitExceeded findCollectionLimitExceeded(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof CollectionLimitExceeded limitExceeded) {
				return limitExceeded;
			}
		}
		return null;
	}

	private Class<?> loadClass(String className) throws ClassNotFoundException {
		ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
		Class<?> clazz = classLoader.loadClass(className);
		ClassLoader actualClassLoader = clazz.getClassLoader();
		if (actualClassLoader == null) {
			throw new IllegalArgumentException(
					"Loading of Bootstrap class such as '" + className + "' is not allowed.");
		}
		else if (actualClassLoader == ClassLoader.getPlatformClassLoader()) {
			throw new IllegalArgumentException("Loading of Platform class such as '" + className + "' is not allowed.");
		}
		return clazz;
	}

	private Type getResolvedType(Class<?> targetClass, @Nullable Object conversionHint) {
		if (conversionHint instanceof MethodParameter param) {
			param = param.nestedIfOptional();
			if (Message.class.isAssignableFrom(param.getParameterType())) {
				param = param.nested();
			}
			Type genericParameterType = param.getNestedGenericParameterType();
			Class<?> contextClass = param.getContainingClass();
			return GenericTypeResolver.resolveType(genericParameterType, contextClass);
		}
		else if (conversionHint instanceof ParameterizedType) {
			return (Type) conversionHint;
		}
		return targetClass;
	}

	/**
	 * Implemented by the exception that reports a JSON array with more elements than allowed.
	 * Does not refer to Jackson, since this converter is also used without it.
	 */
	interface CollectionLimitExceeded {

		/**
		 * Return the message without the reference chain, which may hold keys of the payload.
		 * @return the message
		 */
		String getOriginalMessage();

	}

}
