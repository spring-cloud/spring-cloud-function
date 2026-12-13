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

package org.springframework.cloud.function.context;

import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for the exposure list of {@link FunctionProperties} (GH-1594).
 *
 * @author Chetan Marisetty
 */
public class FunctionPropertiesTests {

	@Test
	void everythingIsExposedByDefault() {
		FunctionProperties properties = new FunctionProperties();

		assertThat(properties.getExposedDefinitions()).isEmpty();
		assertThat(properties.isExposed("anything")).isTrue();
		assertThat(properties.isExposed("foo|bar")).isTrue();
	}

	@Test
	void onlyListedDefinitionsAreExposedOnceTheListIsSet() {
		FunctionProperties properties = new FunctionProperties();
		properties.setExposedDefinitions(Arrays.asList("uppercase", "reverse|uppercase"));

		assertThat(properties.isExposed("uppercase")).isTrue();
		assertThat(properties.isExposed("reverse|uppercase")).isTrue();
		assertThat(properties.isExposed("uppercase|reverse")).isFalse();
		assertThat(properties.isExposed("reverse")).isFalse();
		assertThat(properties.isExposed("upper")).isFalse();
		assertThat(properties.isExposed(null)).isFalse();
	}

	@Test
	void entriesAreNormalized() {
		FunctionProperties properties = new FunctionProperties();
		properties.setExposedDefinitions(Arrays.asList(" uppercase ", "reverse , uppercase", "  ", ""));

		assertThat(properties.getExposedDefinitions()).containsExactly("uppercase", "reverse|uppercase");
		assertThat(properties.isExposed("reverse|uppercase")).isTrue();
	}

	@Test
	void settingAnEmptyListRemovesTheRestriction() {
		FunctionProperties properties = new FunctionProperties();
		properties.setExposedDefinitions(Collections.singletonList("uppercase"));
		properties.setExposedDefinitions(Collections.emptyList());

		assertThat(properties.isExposed("other")).isTrue();
	}

}
