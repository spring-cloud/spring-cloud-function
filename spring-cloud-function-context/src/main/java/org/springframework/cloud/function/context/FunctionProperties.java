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

package org.springframework.cloud.function.context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;

import org.springframework.beans.BeansException;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

/**
 *
 * @author Oleg Zhurakousky
 * @since 3.0
 *
 */
@ConfigurationProperties(prefix = FunctionProperties.PREFIX)
public class FunctionProperties implements EnvironmentAware, ApplicationContextAware {

	/**
	 * The name prefix for properties defined by this properties class.
	 */
	public final static String PREFIX = "spring.cloud.function";

	/**
	 * Name of the header to be used to instruct function to apply this content type for output conversion.
	 */
	public final static String EXPECT_CONTENT_TYPE_HEADER = "expected-content-type";

	/**
	 * SpEL expression to be used with RoutingFunction.
	 */
	public final static String ROUTING_EXPRESSION = PREFIX + ".routing-expression";

	/**
	 * The name of function definition property.
	 */
	public final static String FUNCTION_DEFINITION = PREFIX + ".definition";

	/**
	 * Key for the proxy name.
	 */
	public final static String PROXY = "proxy";

	/**
	 * Definition of the function to be used. This could be function name (e.g., 'myFunction')
	 * or function composition definition (e.g., 'myFunction|yourFunction')
	 */
	private String definition;

	/**
	 * SpEL expression which should result in function definition (e.g., function name or composition instruction).
	 * NOTE: SpEL evaluation context's root object is the input argument (e.g., Message).
	 */
	private String routingExpression;

	/**
	 * List of functions that are not eligible to be registered in Function Catalog.
	 */
	private final List<String> ineligibleDefinitions;

	/**
	 * Function definitions (names, or compositions such as 'foo|bar') that may be reached by external callers,
	 * for example over HTTP. When empty (the default) every eligible function may be reached; when set, any
	 * function that is not listed is treated as not found.
	 */
	private List<String> exposedDefinitions = Collections.emptyList();

	/**
	 * Whether a single eligible function can be looked up when the requested name is absent.
	 */
	private boolean singleFunctionFallbackEnabled = true;

	/**
	 * Whether RoutingFunction uses the 'spring.cloud.function.definition' and
	 * 'spring.cloud.function.routing-expression' message headers to select the function to route to.
	 */
	private boolean headerRoutingEnabled = true;

	private Map<String, FunctionConfigurationProperties> configuration;

	private String expectedContentType;

	private Environment environment;

	private ApplicationContext applicationContext;

	public FunctionProperties() {
		ineligibleDefinitions = new ArrayList<>();
		String[] definitions = new String[] {
				"org.springframework.boot",
				"org.springframework.web.server.adapter.ForwardedHeaderTransformer",
				"org.springframework.cloud.function.cloudevent.CloudEventsFunctionExtensionConfiguration",
				"org.springframework.cloud.function.context.config.FunctionsEndpointAutoConfiguration",
				"classLoaderMetrics",
				"jvmMemoryMetrics",
				"jvmInfoMetrics",
				"jvmCompilationMetrics",
				"uptimeMetrics",
				"kotlinToFunctionTransformer",
				"CloudEventsMessageConverterConfiguration"
		};
		ineligibleDefinitions.addAll(Arrays.asList(definitions));
	}

	public Map<String, FunctionConfigurationProperties> getConfiguration() {
		return configuration;
	}

	public void setConfiguration(Map<String, FunctionConfigurationProperties> configuration) {
		for (Entry<String, FunctionConfigurationProperties> entry : configuration.entrySet()) {
			this.normalizeHeaderMappingExpression(entry, true);
			this.normalizeHeaderMappingExpression(entry, false);
		}

		this.configuration = configuration;
	}

	private void normalizeHeaderMappingExpression(Entry<String,
			FunctionConfigurationProperties> entry, boolean input) {
		String prefix = "spring.cloud.function.configuration." + entry.getKey();
		String propertyX = input ? prefix + ".input-header-mapping-expression." : prefix + ".output-header-mapping-expression.";
		String propertyY = input ? prefix + ".inputHeaderMappingExpression." : prefix + ".outputHeaderMappingExpression.";
		Map<String, Object>  headerMapping = input ? entry.getValue().getInputHeaderMappingExpression()
				: entry.getValue().getOutputHeaderMappingExpression();
		if (!CollectionUtils.isEmpty(headerMapping)) {
			for (String k : headerMapping.keySet()) {
				if (this.environment.containsProperty(propertyX + k) || this.environment.containsProperty(propertyY + k)) {
					Map<String, Object> current = input ? entry.getValue().getInputHeaderMappingExpression()
									: entry.getValue().getOutputHeaderMappingExpression();
					if (current.containsKey("0")) {
						((Map<String, Object>) current.get("0")).put(k, headerMapping.get(k));
					}
					else {
						if (input) {
							entry.getValue().setInputHeaderMappingExpression(Collections.singletonMap("0", current));
						}
						else {
							entry.getValue().setOutputHeaderMappingExpression(Collections.singletonMap("0", current));
						}
						break;
					}
				}
			}
		}
	}

	@Override
	public void setApplicationContext(ApplicationContext applicationContext)
			throws BeansException {
		this.applicationContext = applicationContext;
	}

	public ApplicationContext getApplicationContext() {
		return this.applicationContext;
	}

	public String getDefinition() {
		return definition;
	}

	public void setDefinition(String definition) {
		this.definition = definition;
	}

	public String getRoutingExpression() {
		return routingExpression;
	}

	public void setRoutingExpression(String routingExpression) {
		this.routingExpression = routingExpression;
	}

	public String getExpectedContentType() {
		return this.expectedContentType;
	}

	public void setExpectedContentType(String expectedContentType) {
		this.expectedContentType = expectedContentType;
	}

	@Override
	public void setEnvironment(Environment environment) {
		this.environment = environment;
	}

	public List<String> getIneligibleDefinitions() {
		return new ArrayList<>(this.ineligibleDefinitions);
	}

	public void setIneligibleDefinitions(List<String> definitions) {
		this.ineligibleDefinitions.addAll(definitions);
	}

	public List<String> getExposedDefinitions() {
		return this.exposedDefinitions;
	}

	public void setExposedDefinitions(List<String> definitions) {
		List<String> normalized = new ArrayList<>();
		if (definitions != null) {
			for (String definition : definitions) {
				if (StringUtils.hasText(definition)) {
					normalized.add(definition.replace(',', '|').replaceAll("\\s*\\|\\s*", "|").trim());
				}
			}
		}
		this.exposedDefinitions = Collections.unmodifiableList(normalized);
	}

	/**
	 * Whether the function with the given (normalized) definition may be reached by external callers.
	 * @param functionDefinition the function name or composition, e.g. 'uppercase' or 'foo|bar'
	 * @return true if no exposure list is configured or if the definition is listed
	 */
	public boolean isExposed(String functionDefinition) {
		if (this.exposedDefinitions.isEmpty()) {
			return true;
		}
		return functionDefinition != null && this.exposedDefinitions.contains(functionDefinition.trim());
	}

	public boolean isSingleFunctionFallbackEnabled() {
		return this.singleFunctionFallbackEnabled;
	}

	public void setSingleFunctionFallbackEnabled(boolean singleFunctionFallbackEnabled) {
		this.singleFunctionFallbackEnabled = singleFunctionFallbackEnabled;
	}

	public boolean isHeaderRoutingEnabled() {
		return this.headerRoutingEnabled;
	}

	public void setHeaderRoutingEnabled(boolean headerRoutingEnabled) {
		this.headerRoutingEnabled = headerRoutingEnabled;
	}

	public static class FunctionConfigurationProperties {

		private Map<String, Object> inputHeaderMappingExpression;

		private Map<String, Object> outputHeaderMappingExpression;

		private boolean copyInputHeaders;

		public Map<String, Object> getInputHeaderMappingExpression() {
			return inputHeaderMappingExpression;
		}

		public void setInputHeaderMappingExpression(Map<String, Object> inputHeaderMappingExpression) {
			this.inputHeaderMappingExpression = inputHeaderMappingExpression;
		}

		public Map<String, Object> getOutputHeaderMappingExpression() {
			return outputHeaderMappingExpression;
		}

		public void setOutputHeaderMappingExpression(
				Map<String, Object> outputHeaderMappingExpression) {
			this.outputHeaderMappingExpression = outputHeaderMappingExpression;
		}

		public boolean isCopyInputHeaders() {
			return copyInputHeaders;
		}

		public void setCopyInputHeaders(boolean copyInputHeaders) {
			this.copyInputHeaders = copyInputHeaders;
		}

	}
}
