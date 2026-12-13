/*
 * Copyright 2019-present the original author or authors.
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

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import org.springframework.cloud.function.context.FunctionCatalog;
import org.springframework.cloud.function.context.FunctionProperties;
import org.springframework.cloud.function.context.catalog.SimpleFunctionRegistry.FunctionInvocationWrapper;
import org.springframework.cloud.function.web.FunctionHttpProperties;
import org.springframework.cloud.function.web.constants.WebRequestConstants;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.ResponseEntity.BodyBuilder;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

/**
 * !INTERNAL USE ONLY!
 *
 * @author Oleg Zhurakousky
 *
 */
public final class FunctionWebRequestProcessingHelper {

	private static final Log logger = LogFactory.getLog(FunctionWebRequestProcessingHelper.class);

	private FunctionWebRequestProcessingHelper() {

	}

	public static FunctionInvocationWrapper findFunction(FunctionProperties functionProperties, HttpMethod method, FunctionCatalog functionCatalog,
											Map<String, Object> attributes, String path) {
		if (method.equals(HttpMethod.GET) || method.equals(HttpMethod.POST) || method.equals(HttpMethod.PUT) || method.equals(HttpMethod.DELETE)) {
			return doFindFunction(functionProperties, method, functionCatalog, attributes, path);
		}
		else {
			throw new IllegalStateException("HTTP method '" + method + "' is not supported;");
		}
	}

	public static Object invokeFunction(FunctionInvocationWrapper function, Object input, boolean isMessage) {
		Object result = function.apply(input);
		return postProcessResult(result, isMessage);
	}

	public static boolean isFunctionValidForMethod(String httpMethod, String functionDefinition, FunctionHttpProperties functionHttpProperties) {
		String functionDefinitions = null;
		switch (httpMethod) {
			case "GET":
				functionDefinitions = functionHttpProperties.getGet();
				break;
			case "POST":
				functionDefinitions = functionHttpProperties.getPost();
				break;
			case "PUT":
				functionDefinitions = functionHttpProperties.getPut();
				break;
			case "DELETE":
				functionDefinitions = functionHttpProperties.getDelete();
				break;
			default:
				return false;
		}
		if (StringUtils.hasText(functionDefinitions)) {
			return Arrays.asList(functionDefinitions.split(";")).contains(functionDefinition);
		}
		return true;
	}

	/**
	 * Checks that the path is the prefix itself or lies below it, so that
	 * {@code /functionsfoo} is not considered to be under {@code /functions}.
	 * @param path the request path
	 * @param prefix the configured, non-empty prefix without trailing slash
	 * @return true if the path is under the prefix
	 */
	public static boolean isUnderPrefix(String path, String prefix) {
		return path.equals(prefix) || path.startsWith(prefix + "/");
	}

	/**
	 * Verifies that the function wrapped by the provided {@link FunctionWrapper} is allowed to be
	 * invoked via the provided HTTP method.
	 * @param httpMethod the HTTP method (GET, POST, PUT or DELETE)
	 * @param wrapper the wrapper of the function to be invoked
	 * @param functionHttpProperties the HTTP properties holding the explicit method mappings
	 * @throws ResponseStatusException (405) if the function is not eligible for the HTTP method
	 */
	public static void assertFunctionValidForMethod(String httpMethod, FunctionWrapper wrapper, FunctionHttpProperties functionHttpProperties) {
		String functionDefinition = wrapper.getFunction().getFunctionDefinition();
		if (!isFunctionValidForMethod(httpMethod, functionDefinition, functionHttpProperties)) {
			throw new ResponseStatusException(HttpStatus.METHOD_NOT_ALLOWED, buildBadMappingErrorMessage(httpMethod, functionDefinition));
		}
	}

	public static String buildBadMappingErrorMessage(String httpMethod, String functionDefinition) {
		return "Function '" + functionDefinition + "' is not eligible to be invoked "
				+ "via  " + httpMethod + "  method. This is due to the fact that explicit mappings for " + httpMethod
				+ " are provided via 'spring.cloud.function.http." + httpMethod + "' property "
				+ "and this function is not listed there. Either remove all explicit mappings for " + httpMethod + " or add this function to the list of functions "
				+ "specified in 'spring.cloud.function.http." + httpMethod + "' property.";
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	public static Publisher<?> processRequest(FunctionWrapper wrapper, Object argument, boolean eventStream, List<String> ignoredHeaders, List<String> requestOnlyHeaders) {
		if (argument == null) {
			argument = "";
		}
		FunctionInvocationWrapper function = wrapper.getFunction();

		if (function == null) {
			return Mono.just(ResponseEntity.notFound().build());
		}

		HttpHeaders headers = wrapper.getHeaders();

		Message<?> inputMessage = null;


		MessageBuilder builder = MessageBuilder.withPayload(argument);
		Map<String, Object> clientHeaders = new LinkedHashMap<>(headers.toSingleValueMap());
		// framework headers must not be supplied (or overwritten) by the client
		clientHeaders.keySet().removeIf(HeaderUtils::isReservedHeader);
		builder = builder.copyHeaders(clientHeaders);
		if (!CollectionUtils.isEmpty(wrapper.getParams())) {
			builder = builder.setHeader(HeaderUtils.HTTP_REQUEST_PARAM, wrapper.getParams().toSingleValueMap());
		}
		inputMessage = builder.build();

		if (function.isRoutingFunction()) {
			function.setSkipOutputConversion(true);
		}

		Object result = function.apply(inputMessage);
		if (function.isConsumer()) {
			if (result instanceof Publisher && !function.isComposed()) {
				Mono.from((Publisher) result).subscribe(null, ex -> logger.error("Consumer '"
						+ function.getFunctionDefinition() + "' failed to process the request", (Throwable) ex));
			}
			return "DELETE".equals(wrapper.getMethod()) ?
					Mono.empty() : Mono.just(ResponseEntity.accepted().headers(HeaderUtils.sanitize(headers, ignoredHeaders, requestOnlyHeaders)).build());
		}

		BodyBuilder responseOkBuilder = ResponseEntity.ok().headers(HeaderUtils.sanitize(headers, ignoredHeaders, requestOnlyHeaders));

		Publisher pResult;
		if (result instanceof Publisher publisher) {
			pResult = publisher;
			if (eventStream) {
				return Flux.from(pResult);
			}

			if (pResult instanceof Flux flux) {
				pResult = flux.collectList();
			}
			pResult = Mono.from(pResult);
		}
		else {
			pResult = Mono.just(result);
		}

		return Mono.from(pResult).map(v -> {
			if (v instanceof Iterable<?> i) {
				List<?> aggregatedResult = StreamSupport.stream(i.spliterator(), false)
						.map(m -> m instanceof Message ? processMessage(responseOkBuilder, (Message<?>) m, ignoredHeaders) : m)
						.collect(Collectors.toList());
				return responseOkBuilder.header("content-type", "application/json").body(aggregatedResult);
			}
			else if (v instanceof Message) {
				return responseOkBuilder.body(processMessage(responseOkBuilder, (Message<?>) v, ignoredHeaders));
			}
			else {
				return responseOkBuilder.body(v);
			}
		});
	}

	private static Object processMessage(BodyBuilder responseOkBuilder, Message<?> message, List<String> ignoredHeaders) {
		responseOkBuilder.headers(HeaderUtils.fromMessage(message.getHeaders(), ignoredHeaders));
		return message.getPayload();
	}

	private static FunctionInvocationWrapper doFindFunction(FunctionProperties functionProperties, HttpMethod method, FunctionCatalog functionCatalog,
											Map<String, Object> attributes, String path) {

		String functionDefinition = functionProperties.getDefinition();
		path = path.startsWith("/") ? path.substring(1) : path;
		if (method.equals(HttpMethod.GET)) {
			FunctionInvocationWrapper function = functionCatalog.lookup(path);
			if (function != null && function.isSupplier()) {
				if (!isExposed(functionProperties, function)) {
					return null;
				}
				attributes.put(WebRequestConstants.SUPPLIER, function);
				return function;
			}
		}

		StringBuilder builder = new StringBuilder();
		String name = path;
		String value = null;
		for (String element : path.split("/")) {
			if (builder.length() > 0) {
				builder.append("/");
			}
			builder.append(element);
			name = builder.toString();
			value = path.length() > name.length() ? path.substring(name.length() + 1)
					: null;
			FunctionInvocationWrapper function = functionCatalog.lookup(name);
			if (function != null) {
				return isExposed(functionProperties, function) ? postProcessFunction(function, value, attributes) : null;
			}
		}

		if (StringUtils.hasText(functionDefinition)) {
			FunctionInvocationWrapper function = functionCatalog.lookup(functionDefinition);
			if (function != null) {
				return isExposed(functionProperties, function) ? postProcessFunction(function, value, attributes) : null;
			}
		}
		return null;
	}

	/**
	 * GH-1594: a function that resolves but is not listed in 'spring.cloud.function.exposed-definitions'
	 * (when that list is set) is reported as not found, without falling back to the default definition.
	 */
	private static boolean isExposed(FunctionProperties functionProperties, FunctionInvocationWrapper function) {
		boolean exposed = functionProperties.isExposed(function.getFunctionDefinition());
		if (!exposed && logger.isDebugEnabled()) {
			logger.debug("Function '" + function.getFunctionDefinition()
					+ "' is not listed in 'spring.cloud.function.exposed-definitions'; treating it as not found");
		}
		return exposed;
	}

	private static FunctionInvocationWrapper postProcessFunction(FunctionInvocationWrapper function, String argument,  Map<String, Object> attributes) {
		attributes.put(WebRequestConstants.FUNCTION, function);
		if (argument != null) {
			attributes.put(WebRequestConstants.ARGUMENT, argument);
		}
		return function;
	}

	@SuppressWarnings({ "unchecked", "rawtypes" })
	private static Object postProcessResult(Object result, boolean isMessage) {
		if (result instanceof Flux flux) {
			result = flux.map(v -> postProcessResult(v, isMessage));
		}
		else if (result instanceof Mono mono) {
			result = mono.map(v -> postProcessResult(v, isMessage));
		}
		else if (result instanceof byte[]) {
			result = new String((byte[]) result, StandardCharsets.UTF_8);
		}
		return result;
	}

}
