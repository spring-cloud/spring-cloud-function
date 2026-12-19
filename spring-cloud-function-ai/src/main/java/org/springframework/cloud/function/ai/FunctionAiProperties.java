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

package org.springframework.cloud.function.ai;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration of the catalog functions that are published as Spring AI tools.
 *
 * @author Oleksii Fenin
 * @since 5.1.2
 */
@ConfigurationProperties(FunctionAiProperties.PREFIX)
public class FunctionAiProperties {

	/**
	 * The prefix of the properties.
	 */
	public static final String PREFIX = "spring.cloud.function.ai";

	/**
	 * Tools to publish, keyed by tool name. Nothing is published unless listed here.
	 */
	private Map<String, Tool> tools = new LinkedHashMap<>();

	public Map<String, Tool> getTools() {
		return this.tools;
	}

	public void setTools(Map<String, Tool> tools) {
		this.tools = tools;
	}

	/**
	 * A single tool backed by a catalog function.
	 */
	public static class Tool {

		/**
		 * Definition of the function to invoke, such as 'uppercase' or 'lookupOrder|enrich'.
		 * Defaults to the tool name.
		 */
		private String definition;

		/**
		 * Description the model sees. Defaults to one derived from the function definition.
		 */
		private String description;

		/**
		 * Whether the function result is returned to the caller directly instead of being sent back to the model.
		 */
		private boolean returnDirect;

		public String getDefinition() {
			return this.definition;
		}

		public void setDefinition(String definition) {
			this.definition = definition;
		}

		public String getDescription() {
			return this.description;
		}

		public void setDescription(String description) {
			this.description = description;
		}

		public boolean isReturnDirect() {
			return this.returnDirect;
		}

		public void setReturnDirect(boolean returnDirect) {
			this.returnDirect = returnDirect;
		}

	}

}
