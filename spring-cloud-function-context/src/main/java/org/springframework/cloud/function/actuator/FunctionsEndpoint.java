/*
 * Copyright 2021-present the original author or authors.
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

package org.springframework.cloud.function.actuator;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.cloud.function.context.FunctionCatalog;
import org.springframework.cloud.function.context.FunctionRegistration;
import org.springframework.cloud.function.context.catalog.FunctionTypeUtils;
import org.springframework.cloud.function.context.catalog.SimpleFunctionRegistry.FunctionInvocationWrapper;
import org.springframework.util.StringUtils;

/**
 *
 * Actuator endpoint to access {@link FunctionCatalog}.
 *
 * @author Oleg Zhurakousky
 * @author Chetan Marisetty
 * @since 3.2
 */
@Endpoint(id = "functions")
public class FunctionsEndpoint {

	private static final ObjectMapper SCHEMA_READER = new ObjectMapper();

	private final FunctionCatalog functionCatalog;

	public FunctionsEndpoint(FunctionCatalog functionCatalog) {
		this.functionCatalog = functionCatalog;
	}

	@ReadOperation
	public Map<String, Map<String, Object>> listAll() {
		Map<String, Map<String, Object>> allFunctions = new TreeMap<>();
		Set<String> names = functionCatalog.getNames(null);
		for (String name : names) {
			FunctionInvocationWrapper function = functionCatalog.lookup(name);
			if (function != null) {
				Map<String, Object> functionMap = new LinkedHashMap<>();
				if (function.isFunction()) {
					functionMap.put("type", "FUNCTION");
					functionMap.put("input-type", this.toSimplePolyIn(function));
					functionMap.put("output-type", this.toSimplePolyOut(function));
				}
				else if (function.isConsumer()) {
					functionMap.put("type", "CONSUMER");
					functionMap.put("input-type", this.toSimplePolyIn(function));
				}
				else {
					functionMap.put("type", "SUPPLIER");
					functionMap.put("output-type", this.toSimplePolyOut(function));
				}
				this.addMetadata(name, function, functionMap);
				allFunctions.put(name, functionMap);
			}
		}

		return allFunctions;
	}

	private void addMetadata(String name, FunctionInvocationWrapper function, Map<String, Object> functionMap) {
		FunctionRegistration<?> registration = this.functionCatalog.getRegistration(name);
		if (registration == null) {
			return;
		}
		if (StringUtils.hasText(registration.getDescription())) {
			functionMap.put("description", registration.getDescription());
		}
		if (!function.isSupplier()) {
			String inputSchema = registration.getInputSchema();
			if (inputSchema != null) {
				functionMap.put("input-schema", this.toJsonObject(inputSchema));
			}
		}
	}

	private Object toJsonObject(String json) {
		try {
			return SCHEMA_READER.readValue(json, Map.class);
		}
		catch (JacksonException ex) {
			return json;
		}
	}

	private String toSimplePolyOut(FunctionInvocationWrapper function) {
		return FunctionTypeUtils.getRawType(function.getItemType(function.getOutputType())).getSimpleName().toLowerCase(Locale.ROOT);
	}

	private String toSimplePolyIn(FunctionInvocationWrapper function) {
		return FunctionTypeUtils.getRawType(function.getItemType(function.getInputType())).getSimpleName().toLowerCase(Locale.ROOT);
	}
}
