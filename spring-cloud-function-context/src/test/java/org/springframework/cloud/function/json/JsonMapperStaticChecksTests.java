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

package org.springframework.cloud.function.json;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import reactor.util.function.Tuples;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the behavior of the static checks of {@link JsonMapper}.
 */
public class JsonMapperStaticChecksTests {

	private static byte[] bytes(String value) {
		return value.getBytes(StandardCharsets.UTF_8);
	}

	@Test
	public void objectsArraysAndQuotedStringsAreJson() {
		for (String json : new String[] {"{}", "{\"a\":1}", "[1,2]", "[]", "\"text\"", "true", "null", "1.5",
				"123456789012", " {} "}) {
			assertThat(JsonMapper.isJsonString(json)).as(json).isTrue();
			assertThat(JsonMapper.isJsonString(bytes(json))).as("bytes " + json).isTrue();
		}
	}

	@Test
	public void integersAndInvalidJsonAreNotJsonStrings() {
		for (String text : new String[] {"123", "-5", "0", "abc", "{", "[1,", "{a:1}", "{} {}", "+7"}) {
			assertThat(JsonMapper.isJsonString(text)).as(text).isFalse();
		}
	}

	@Test
	public void valuesThatAreNeitherStringsNorBytesAreNotJsonStrings() {
		assertThat(JsonMapper.isJsonString(null)).isFalse();
		assertThat(JsonMapper.isJsonString(5)).isFalse();
		assertThat(JsonMapper.isJsonString(Map.of("a", 1))).isFalse();
	}

	@Test
	public void emptyAndBlankStringsKeepTheirCurrentClassification() {
		for (String text : new String[] {"", " "}) {
			assertThat(JsonMapper.isJsonString(text)).as("'" + text + "'").isTrue();
			assertThat(JsonMapper.isJsonString(bytes(text))).as("bytes '" + text + "'").isTrue();
		}
	}

	@Test
	public void collectionDetection() {
		assertThat(JsonMapper.isJsonStringRepresentsCollection("[1,2]")).isTrue();
		assertThat(JsonMapper.isJsonStringRepresentsCollection(bytes("[{\"a\":1}]"))).isTrue();
		assertThat(JsonMapper.isJsonStringRepresentsCollection(List.of("a"))).isTrue();
		assertThat(JsonMapper.isJsonStringRepresentsCollection(Tuples.of(1, 2))).isFalse();
		assertThat(JsonMapper.isJsonStringRepresentsCollection("{}")).isFalse();
		assertThat(JsonMapper.isJsonStringRepresentsCollection("[1,")).isFalse();
		assertThat(JsonMapper.isJsonStringRepresentsCollection("text")).isFalse();
		assertThat(JsonMapper.isJsonStringRepresentsCollection(5)).isFalse();
		assertThat(JsonMapper.isJsonStringRepresentsCollection(null)).isFalse();
	}

	@Test
	public void mapDetection() {
		assertThat(JsonMapper.isJsonStringRepresentsMap("{\"a\":1}")).isTrue();
		assertThat(JsonMapper.isJsonStringRepresentsMap(bytes("{}"))).isTrue();
		assertThat(JsonMapper.isJsonStringRepresentsMap("[]")).isFalse();
		assertThat(JsonMapper.isJsonStringRepresentsMap("{")).isFalse();
		assertThat(JsonMapper.isJsonStringRepresentsMap("text")).isFalse();
		assertThat(JsonMapper.isJsonStringRepresentsMap(Map.of("a", 1))).isFalse();
		assertThat(JsonMapper.isJsonStringRepresentsMap(null)).isFalse();
	}

	@Test
	public void contentTypeDetection() {
		assertThat(JsonMapper.isJsonContentType("application/json")).isTrue();
		assertThat(JsonMapper.isJsonContentType("application/json;charset=UTF-8")).isTrue();
		assertThat(JsonMapper.isJsonContentType("application/*")).isTrue();
		assertThat(JsonMapper.isJsonContentType("text/plain")).isFalse();
		assertThat(JsonMapper.isJsonContentType("not a mime type")).isFalse();
		assertThat(JsonMapper.isJsonContentType(null)).isFalse();
	}

}
