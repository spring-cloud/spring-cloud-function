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

package org.springframework.cloud.function.context.catalog;

import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.springframework.core.ResolvableType;
import org.springframework.messaging.Message;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Chetan Marisetty
 */
public class FunctionInputSchemaGeneratorTests {

	private final ObjectMapper mapper = new ObjectMapper();

	@Test
	public void pojoInputProducesObjectSchema() {
		JsonNode schema = this.schemaOf(this.functionType(Person.class, String.class));
		assertThat(schema.get("$schema").asString()).isEqualTo(FunctionInputSchemaGenerator.SCHEMA_DIALECT);
		assertThat(schema.get("type").asString()).isEqualTo("object");
		JsonNode properties = schema.get("properties");
		assertThat(properties.get("name").get("type").asString()).isEqualTo("string");
		assertThat(properties.get("age").get("type").asString()).isEqualTo("integer");
		assertThat(properties.get("tags").get("type").asString()).isEqualTo("array");
		assertThat(properties.get("tags").get("items").get("type").asString()).isEqualTo("string");
		assertThat(properties.get("attributes").get("type").asString()).isEqualTo("object");
		assertThat(properties.get("attributes").get("additionalProperties").get("type").asString()).isEqualTo("integer");
		assertThat(properties.get("address").get("properties").get("city").get("type").asString()).isEqualTo("string");
		JsonNode status = properties.get("status");
		assertThat(status.get("type").asString()).isEqualTo("string");
		assertThat(status.get("enum").size()).isEqualTo(2);
		assertThat(status.get("enum").get(0).asString()).isEqualTo("ACTIVE");
		assertThat(properties.has("class")).isFalse();
	}

	@Test
	public void recordInputListsRequiredComponents() {
		JsonNode schema = this.schemaOf(this.functionType(Payment.class, String.class));
		assertThat(schema.get("properties").get("id").get("type").asString()).isEqualTo("string");
		assertThat(schema.get("properties").get("amount").get("type").asString()).isEqualTo("number");
		assertThat(schema.get("required").size()).isEqualTo(2);
		assertThat(schema.get("required").get(0).asString()).isEqualTo("id");
		assertThat(schema.get("required").get(1).asString()).isEqualTo("amount");
	}

	@Test
	public void reactiveAndMessageWrappersAreUnwrapped() {
		ResolvableType messageOfPerson = ResolvableType.forClassWithGenerics(Message.class, Person.class);
		ResolvableType fluxOfMessages = ResolvableType.forClassWithGenerics(Flux.class, messageOfPerson);
		Type consumerType = ResolvableType.forClassWithGenerics(Consumer.class, fluxOfMessages).getType();
		JsonNode schema = this.schemaOf(consumerType);
		assertThat(schema.get("type").asString()).isEqualTo("object");
		assertThat(schema.get("properties").has("name")).isTrue();
	}

	@Test
	public void scalarInputProducesScalarSchema() {
		JsonNode schema = this.schemaOf(this.functionType(String.class, String.class));
		assertThat(schema.get("type").asString()).isEqualTo("string");
	}

	@Test
	public void noSchemaForSupplierObjectOrNullType() {
		Type supplierType = ResolvableType.forClassWithGenerics(Supplier.class, String.class).getType();
		assertThat(FunctionInputSchemaGenerator.generateInputSchema(supplierType)).isNull();
		assertThat(FunctionInputSchemaGenerator.generateInputSchema(this.functionType(Object.class, Object.class))).isNull();
		assertThat(FunctionInputSchemaGenerator.generateInputSchema(null)).isNull();
	}

	@Test
	public void recursiveTypesDoNotOverflow() {
		JsonNode schema = this.schemaOf(this.functionType(TreeNode.class, String.class));
		JsonNode properties = schema.get("properties");
		assertThat(properties.get("label").get("type").asString()).isEqualTo("string");
		assertThat(properties.get("parent").isEmpty()).isTrue();
		assertThat(properties.get("children").get("type").asString()).isEqualTo("array");
		assertThat(properties.get("children").get("items").isEmpty()).isTrue();
	}

	private Type functionType(Class<?> input, Class<?> output) {
		return ResolvableType.forClassWithGenerics(Function.class, input, output).getType();
	}

	private JsonNode schemaOf(Type functionType) {
		String schema = FunctionInputSchemaGenerator.generateInputSchema(functionType);
		assertThat(schema).isNotNull();
		return this.mapper.readTree(schema);
	}

	public enum Status {

		ACTIVE, INACTIVE

	}

	public record Payment(String id, BigDecimal amount) {
	}

	public static class Address {

		private String city;

		public String getCity() {
			return this.city;
		}

		public void setCity(String city) {
			this.city = city;
		}

	}

	public static class Person {

		private String name;

		private int age;

		private List<String> tags;

		private Map<String, Integer> attributes;

		private Address address;

		private Status status;

		public String getName() {
			return this.name;
		}

		public void setName(String name) {
			this.name = name;
		}

		public int getAge() {
			return this.age;
		}

		public void setAge(int age) {
			this.age = age;
		}

		public List<String> getTags() {
			return this.tags;
		}

		public void setTags(List<String> tags) {
			this.tags = tags;
		}

		public Map<String, Integer> getAttributes() {
			return this.attributes;
		}

		public void setAttributes(Map<String, Integer> attributes) {
			this.attributes = attributes;
		}

		public Address getAddress() {
			return this.address;
		}

		public void setAddress(Address address) {
			this.address = address;
		}

		public Status getStatus() {
			return this.status;
		}

		public void setStatus(Status status) {
			this.status = status;
		}

	}

	public static class TreeNode {

		private String label;

		private TreeNode parent;

		private List<TreeNode> children;

		public String getLabel() {
			return this.label;
		}

		public void setLabel(String label) {
			this.label = label;
		}

		public TreeNode getParent() {
			return this.parent;
		}

		public void setParent(TreeNode parent) {
			this.parent = parent;
		}

		public List<TreeNode> getChildren() {
			return this.children;
		}

		public void setChildren(List<TreeNode> children) {
			this.children = children;
		}

	}

}
