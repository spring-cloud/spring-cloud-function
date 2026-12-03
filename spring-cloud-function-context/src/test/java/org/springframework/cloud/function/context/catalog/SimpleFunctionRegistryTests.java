/*
 * Copyright 2012-present the original author or authors.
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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.google.gson.Gson;
import com.google.protobuf.StringValue;
import io.micrometer.observation.tck.TestObservationRegistry;
import io.micrometer.observation.tck.TestObservationRegistryAssert;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cloud.function.context.FunctionCatalog;
import org.springframework.cloud.function.context.FunctionRegistration;
import org.springframework.cloud.function.context.FunctionRegistry;
import org.springframework.cloud.function.context.HybridFunctionalRegistrationTests.UppercaseFunction;
import org.springframework.cloud.function.context.catalog.SimpleFunctionRegistry.FunctionInvocationWrapper;
import org.springframework.cloud.function.context.config.JsonMessageConverter;
import org.springframework.cloud.function.context.config.SmartCompositeMessageConverter;
import org.springframework.cloud.function.json.GsonMapper;
import org.springframework.cloud.function.json.JacksonMapper;
import org.springframework.cloud.function.json.JsonMapper;
import org.springframework.cloud.function.observability.ObservationFunctionAroundWrapper;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.ResolvableType;
import org.springframework.core.convert.ConversionService;
import org.springframework.core.convert.support.DefaultConversionService;
import org.springframework.kafka.support.KafkaNull;
import org.springframework.lang.Nullable;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.converter.AbstractMessageConverter;
import org.springframework.messaging.converter.ByteArrayMessageConverter;
import org.springframework.messaging.converter.CompositeMessageConverter;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.messaging.converter.ProtobufMessageConverter;
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.MimeType;
import org.springframework.util.ReflectionUtils;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * @author Oleg Zhurakousky
 * @author Soby Chacko
 * @author Chris Bono
 */
public class SimpleFunctionRegistryTests {

	private CompositeMessageConverter messageConverter;

	private ConversionService conversionService;

	@BeforeEach
	public void before() {
		List<MessageConverter> messageConverters = new ArrayList<>();
		JsonMapper jsonMapper = new GsonMapper(new Gson());
		messageConverters.add(new JsonMessageConverter(jsonMapper));
		messageConverters.add(new ByteArrayMessageConverter());
		messageConverters.add(new StringMessageConverter());
		this.messageConverter = new SmartCompositeMessageConverter(messageConverters);

		this.conversionService = new DefaultConversionService();
	}

	@Test
	public void testAroundWrapperAppliedAfterNonMessageInvocation() {
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new GsonMapper(new Gson()));
		AtomicInteger aroundInvocations = new AtomicInteger();
		ReflectionTestUtils.setField(catalog, "functionAroundWrapper", new FunctionAroundWrapper() {
			@Override
			protected Object doApply(Object input, FunctionInvocationWrapper targetFunction) {
				aroundInvocations.incrementAndGet();
				return targetFunction.apply(input);
			}
		});
		Function<String, String> uppercase = String::toUpperCase;
		catalog.register(new FunctionRegistration<>(uppercase, "uppercase")
				.type(ResolvableType.forClassWithGenerics(Function.class, String.class, String.class).getType()));
		FunctionInvocationWrapper function = catalog.lookup("uppercase");

		// non-Message input is not advised, but must not leave the wrapper stuck in 'wrapped' state
		function.apply("a");
		assertThat(aroundInvocations.get()).isEqualTo(0);

		function.apply(MessageBuilder.withPayload("b").build());
		assertThat(aroundInvocations.get()).isEqualTo(1);
		function.apply(MessageBuilder.withPayload("c").build());
		assertThat(aroundInvocations.get()).isEqualTo(2);
	}

	@Test
	public void testNamesNotResolvedForAlreadyCachedFunctionDefinition() {
		AtomicInteger getNamesInvocations = new AtomicInteger();
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new GsonMapper(new Gson())) {
			@Override
			public java.util.Set<String> getNames(Class<?> type) {
				getNamesInvocations.incrementAndGet();
				return super.getNames(type);
			}
		};
		Type type = ResolvableType.forClassWithGenerics(Function.class, String.class, String.class).getType();
		Function<String, String> uppercase = String::toUpperCase;
		Function<String, String> reverse = v -> new StringBuilder(v).reverse().toString();
		catalog.register(new FunctionRegistration<>(uppercase, "uppercase").type(type));
		catalog.register(new FunctionRegistration<>(reverse, "reverse").type(type));

		Object first = catalog.lookup("uppercase,reverse");
		assertThat(first).isNotNull();
		int afterFirstLookup = getNamesInvocations.get();

		assertThat((Object) catalog.lookup("uppercase,reverse")).isSameAs(first);
		assertThat((Object) catalog.lookup("uppercase|reverse")).isSameAs(first);
		assertThat(getNamesInvocations.get()).isEqualTo(afterFirstLookup);
	}

	@Test
	public void testAroundWrapperAppliedToConcurrentInvocations() throws Exception {
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new GsonMapper(new Gson()));
		AtomicInteger aroundInvocations = new AtomicInteger();
		CountDownLatch firstEnteredAround = new CountDownLatch(1);
		CountDownLatch secondCallCompleted = new CountDownLatch(1);
		ReflectionTestUtils.setField(catalog, "functionAroundWrapper", new FunctionAroundWrapper() {
			@Override
			protected Object doApply(Object input, FunctionInvocationWrapper targetFunction) {
				if (aroundInvocations.incrementAndGet() == 1) {
					firstEnteredAround.countDown();
					try {
						assertThat(secondCallCompleted.await(5, TimeUnit.SECONDS)).isTrue();
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
						throw new IllegalStateException(ex);
					}
				}
				return targetFunction.apply(input);
			}
		});
		Function<String, String> uppercase = value -> value.toUpperCase(Locale.ROOT);
		catalog.register(new FunctionRegistration<>(uppercase, "uppercase")
				.type(ResolvableType.forClassWithGenerics(Function.class, String.class, String.class).getType()));
		FunctionInvocationWrapper function = catalog.lookup("uppercase");

		ExecutorService executor = Executors.newSingleThreadExecutor();
		try {
			CompletableFuture<String> firstResult = CompletableFuture.supplyAsync(
					() -> (String) function.apply(MessageBuilder.withPayload("first").build()), executor);

			assertThat(firstEnteredAround.await(5, TimeUnit.SECONDS)).isTrue();

			String secondResult;
			try {
				secondResult = (String) function.apply(MessageBuilder.withPayload("second").build());
			}
			finally {
				secondCallCompleted.countDown();
			}

			assertThat(secondResult).isEqualTo("SECOND");
			assertThat(firstResult.get(5, TimeUnit.SECONDS)).isEqualTo("FIRST");
			assertThat(aroundInvocations.get()).isEqualTo(2);

			String thirdResult = (String) function.apply(MessageBuilder.withPayload("third").build());
			assertThat(thirdResult).isEqualTo("THIRD");
			assertThat(aroundInvocations.get()).isEqualTo(3);
		}
		finally {
			executor.shutdownNow();
		}
	}

	@Test
	public void testObservationAroundWrapperAppliedUnderConcurrentLoad() throws Exception {
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new GsonMapper(new Gson()));
		TestObservationRegistry observationRegistry = TestObservationRegistry.create();
		ReflectionTestUtils.setField(catalog, "functionAroundWrapper",
				new ObservationFunctionAroundWrapper(observationRegistry, null));
		Function<String, String> uppercase = value -> {
			Thread.yield();
			return value.toUpperCase(Locale.ROOT);
		};
		catalog.register(new FunctionRegistration<>(uppercase, "uppercase")
				.type(ResolvableType.forClassWithGenerics(Function.class, String.class, String.class).getType()));
		FunctionInvocationWrapper function = catalog.lookup("uppercase");

		int threadCount = 8;
		int invocationsPerThread = 25;
		int totalInvocations = threadCount * invocationsPerThread;
		CountDownLatch startGate = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(threadCount);
		try {
			List<CompletableFuture<Void>> futures = IntStream.range(0, threadCount)
					.mapToObj(threadIdx -> CompletableFuture.runAsync(() -> {
						try {
							assertThat(startGate.await(5, TimeUnit.SECONDS)).isTrue();
						}
						catch (InterruptedException ex) {
							Thread.currentThread().interrupt();
							throw new IllegalStateException(ex);
						}
						for (int i = 0; i < invocationsPerThread; i++) {
							String payload = "msg-" + threadIdx + "-" + i;
							String result = (String) function
									.apply(MessageBuilder.withPayload(payload).build());
							assertThat(result).isEqualTo(payload.toUpperCase(Locale.ROOT));
						}
					}, executor))
					.toList();
			startGate.countDown();
			CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).get(15, TimeUnit.SECONDS);

			TestObservationRegistryAssert.assertThat(observationRegistry)
					.hasNumberOfObservationsWithNameEqualTo("spring.cloud.function", totalInvocations);
		}
		finally {
			executor.shutdownNow();
		}
	}

	@Test
	public void testWrappedFunctionCacheEvictsLeastRecentlyUsed() {
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new GsonMapper(new Gson()), null, null, 2);
		Type type = ResolvableType.forClassWithGenerics(Function.class, String.class, String.class).getType();
		for (String name : new String[] {"a", "b", "c"}) {
			Function<String, String> f = v -> v;
			catalog.register(new FunctionRegistration<>(f, name).type(type));
		}
		Object a = catalog.lookup("a");
		catalog.lookup("b");
		assertThat((Object) catalog.lookup("a")).isSameAs(a); // 'a' is now most recently used
		catalog.lookup("c"); // exceeds cache size; least recently used ('b') must be evicted
		assertThat((Object) catalog.lookup("a")).isSameAs(a);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"aaaaaaaaaa", // no problem
		"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa]" // protobuf encoder prepends '[' for length (91 bytes)
	})
	public void testSCF1094(String stringValue) throws IOException {

		Function<StringValue, String> getValue = msg -> msg != null ? msg.getValue() : null;
		Type functionType = ResolvableType.forClassWithGenerics(Function.class, ResolvableType.forClass(StringValue.class), ResolvableType.forClass(String.class)).getType();

		var catalog = new SimpleFunctionRegistry(this.conversionService, new CompositeMessageConverter(List.of(new ProtobufMessageConverter())), new JacksonMapper(new ObjectMapper()));
		catalog.register(new FunctionRegistration<>(getValue, "getValue").type(functionType));
		FunctionInvocationWrapper lookedUpFunction = catalog.lookup("getValue");

		ByteArrayOutputStream payload = new ByteArrayOutputStream();
		StringValue.newBuilder()
			.setValue(stringValue)
			.build()
			.writeTo(payload);

		var inputMessage = MessageBuilder.withPayload(payload.toByteArray())
			.setHeader("contentType", "application/x-protobuf")
			.build();

		assertThat(lookedUpFunction.apply(inputMessage)).isEqualTo(stringValue);
	}

	@Test
	public void concurrencyRegistrationTest() throws Exception {
		Echo function = new Echo();
		FunctionRegistration<Echo> registration = new FunctionRegistration<>(
				function, "echo").type(Echo.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		ExecutorService executor = Executors.newCachedThreadPool();
		for (int i = 0; i < 1000; i++) {
			executor.execute(() -> catalog.register(registration));
		}
		Thread.sleep(1000);
		Field frField = ReflectionUtils.findField(catalog.getClass(), "functionRegistrations");
		frField.setAccessible(true);
		Collection<?> c = (Collection<?>) frField.get(catalog);
		assertThat(c.size()).isEqualTo(1);
	}

	@Test
	public void testKafkaNullWithConcreteConsumerTypeNoLongerReachesFunctionAsRawMessage() {
		// Regression test for #1448: a Kafka tombstone (KafkaNull payload) bound
		// to a Consumer<ConcreteType> used to bypass conversion entirely and
		// reach the function as a raw, unconverted Message, throwing an opaque
		// "GenericMessage cannot be cast to <Type>" ClassCastException that gave
		// no hint a Kafka tombstone was involved.
		//
		// With the fix, the message now flows through the same conversion path
		// as any other message. For a plain (non-generic) declared parameter
		// type such as this one, SmartCompositeMessageConverter's two-argument
		// fromMessage(Message, Class) overload does not consult a registered
		// MessageConverterHelper when every converter quietly returns null
		// (only when a converter throws), so the failure still surfaces as a
		// ClassCastException here rather than a MessageConversionException --
		// a pre-existing, orthogonal limitation of that overload, unrelated to
		// this fix. But the payload is now unwrapped before the cast, so the
		// exception names the real cause (KafkaNull) instead of the opaque
		// wrapping Message type -- a genuine diagnostic improvement.
		CompositeMessageConverter converter = new SmartCompositeMessageConverter(
				List.of(new ByteArrayMessageConverter()));

		FunctionRegistration<ConsumePerson> registration = new FunctionRegistration<>(
				new ConsumePerson(), "consumePerson").type(ConsumePerson.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, converter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(registration);
		FunctionInvocationWrapper lookedUpFunction = catalog.lookup("consumePerson");

		Message<Object> kafkaNullMessage = MessageBuilder.withPayload((Object) KafkaNull.INSTANCE).build();

		Assertions.assertThatThrownBy(() -> lookedUpFunction.apply(kafkaNullMessage))
				.isInstanceOf(ClassCastException.class)
				.hasMessageContaining("KafkaNull")
				.hasMessageNotContaining("GenericMessage");
	}

	@Test
	public void testKafkaNullWithMessageTypedConsumerStillPassesThroughUnconverted() {
		// A function genuinely declared to accept Message<?>/KafkaNull must keep
		// working exactly as before -- only the mismatched-type case changes.
		ConsumeMessage function = new ConsumeMessage();
		FunctionRegistration<ConsumeMessage> registration = new FunctionRegistration<>(
				function, "consumeMessage").type(ConsumeMessage.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(registration);
		FunctionInvocationWrapper lookedUpFunction = catalog.lookup("consumeMessage");

		Message<Object> kafkaNullMessage = MessageBuilder.withPayload((Object) KafkaNull.INSTANCE).build();
		lookedUpFunction.apply(kafkaNullMessage);

		assertThat(function.received).isNotNull();
		assertThat(function.received.getPayload()).isSameAs(KafkaNull.INSTANCE);
	}

	@Test
	public void testCachingOfFunction() {
		Echo function = new Echo();
		FunctionRegistration<Echo> registration = new FunctionRegistration<>(
				function, "echo").type(Echo.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(registration);

		FunctionInvocationWrapper json = catalog.lookup("echo", "application/json");
		FunctionInvocationWrapper text = catalog.lookup("echo", "text/plain");
		FunctionInvocationWrapper other = catalog.lookup("echo", "foo/bar");
		FunctionInvocationWrapper cached = catalog.lookup("echo");

		assertThat(json).isNotSameAs(text).isNotSameAs(other).isNotSameAs(cached);
		assertThat(text).isNotSameAs(other);
		assertThat((String[]) ReflectionTestUtils.getField(json, "expectedOutputContentType"))
				.containsExactly("application/json");
		assertThat((String[]) ReflectionTestUtils.getField(text, "expectedOutputContentType"))
				.containsExactly("text/plain");
		assertThat((String[]) ReflectionTestUtils.getField(other, "expectedOutputContentType"))
				.containsExactly("foo/bar");
		assertThat(ReflectionTestUtils.getField(cached, "expectedOutputContentType")).isNull();

		@SuppressWarnings("unchecked")
		Map<String, FunctionInvocationWrapper> definitions = (Map<String, FunctionInvocationWrapper>) ReflectionTestUtils
				.getField(catalog, "wrappedFunctionDefinitions");
		assertThat(definitions).hasSize(1);
		assertThat(definitions.get("echo")).isSameAs(cached);

		json.setSkipOutputConversion(true);
		assertThat(json.isSkipOutputConversion()).isTrue();
		assertThat(cached.isSkipOutputConversion()).isFalse();
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testConcurrentLookupsKeepExpectedOutputContentType() throws Exception {
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(new FunctionRegistration<>(new UpperCase(), "uppercase").type(UpperCase.class));

		ExecutorService executor = Executors.newFixedThreadPool(2);
		CountDownLatch startGate = new CountDownLatch(1);
		try {
			CompletableFuture<FunctionInvocationWrapper> jsonLookup = CompletableFuture.supplyAsync(() -> {
				try {
					assertThat(startGate.await(5, TimeUnit.SECONDS)).isTrue();
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException(ex);
				}
				return catalog.lookup("uppercase", "application/json");
			}, executor);
			CompletableFuture<FunctionInvocationWrapper> textLookup = CompletableFuture.supplyAsync(() -> {
				try {
					assertThat(startGate.await(5, TimeUnit.SECONDS)).isTrue();
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException(ex);
				}
				return catalog.lookup("uppercase", "text/plain");
			}, executor);
			startGate.countDown();
			FunctionInvocationWrapper json = jsonLookup.get(5, TimeUnit.SECONDS);
			FunctionInvocationWrapper text = textLookup.get(5, TimeUnit.SECONDS);

			assertThat(json).isNotSameAs(text);
			assertThat((String[]) ReflectionTestUtils.getField(json, "expectedOutputContentType"))
					.containsExactly("application/json");
			assertThat((String[]) ReflectionTestUtils.getField(text, "expectedOutputContentType"))
					.containsExactly("text/plain");

			Message<String> singleValueMessage = MessageBuilder.withPayload("\"ricky\"").build();
			Object result = json.apply(singleValueMessage);
			assertThat(result).isInstanceOf(Message.class);
			assertThat(((Message<byte[]>) result).getPayload()).isEqualTo("\"RICKY\"".getBytes());

			FunctionInvocationWrapper cached = catalog.lookup("uppercase");
			assertThat(cached).isNotSameAs(json).isNotSameAs(text);
			assertThat(ReflectionTestUtils.getField(cached, "expectedOutputContentType")).isNull();
			Map<String, FunctionInvocationWrapper> definitions = (Map<String, FunctionInvocationWrapper>) ReflectionTestUtils
					.getField(catalog, "wrappedFunctionDefinitions");
			assertThat(definitions).hasSize(1);
			assertThat(definitions.get("uppercase")).isSameAs(cached);
		}
		finally {
			executor.shutdownNow();
		}
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testComposedLookupWithMimeTypeKeepsComposition() {
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(new FunctionRegistration<>(new UpperCase(), "uppercase").type(UpperCase.class));
		catalog.register(new FunctionRegistration<>(new Reverse(), "reverse").type(Reverse.class));

		FunctionInvocationWrapper composed = catalog.lookup("uppercase|reverse", "application/json");
		FunctionInvocationWrapper cached = catalog.lookup("uppercase|reverse");

		assertThat(composed.isComposed()).isTrue();
		assertThat(composed).isNotSameAs(cached);
		assertThat(composed.getTarget()).isSameAs(cached.getTarget());
		assertThat((String[]) ReflectionTestUtils.getField(composed, "expectedOutputContentType"))
				.containsExactly("application/json");
		assertThat(ReflectionTestUtils.getField(cached, "expectedOutputContentType")).isNull();

		Object result = composed.apply("ab");
		assertThat(result).isInstanceOf(Message.class);
		assertThat(((Message<byte[]>) result).getPayload()).isEqualTo("\"BA\"".getBytes());

		assertThat((Object) catalog.lookup("not-a-function", "application/json")).isNull();
		Map<String, FunctionInvocationWrapper> definitions = (Map<String, FunctionInvocationWrapper>) ReflectionTestUtils
				.getField(catalog, "wrappedFunctionDefinitions");
		assertThat(definitions).hasSize(1);
		assertThat(definitions).doesNotContainKey("not-a-function");
		assertThat(definitions.get("uppercase|reverse")).isSameAs(cached);
	}

	@Test
	public void testNoCachingOfFunction() {
		Echo function = new Echo();
		FunctionRegistration<Echo> registration = new FunctionRegistration<>(
				function, "echo").type(Echo.class);
		registration.getProperties().put("singleton", "false");
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(registration);

		FunctionInvocationWrapper instanceA = catalog.lookup("echo", "application/json");
		FunctionInvocationWrapper instanceb = catalog.lookup("echo", "text/plain");
		FunctionInvocationWrapper instanceC = catalog.lookup("echo", "foo/bar");

		assertThat(instanceA).isNotSameAs(instanceb).isNotSameAs(instanceC);
	}

	@Test
	public void testSCF768() {
		ResolvableType map = ResolvableType.forClassWithGenerics(Map.class, String.class, Person.class);
		Type functionType = ResolvableType.forClassWithGenerics(Function.class, map, ResolvableType.forClass(String.class)).getType();

		Function<Map<String, Person>, String> function = persons -> {
			for (Entry<String, Person> entry : persons.entrySet()) {
				assertThat(entry.getValue().getName()).isNotEmpty(); // would fail if value would not be converted to Person
			}
			return persons.toString();
		};

		FunctionRegistration<Function<Map<String, Person>, String>> registration = new FunctionRegistration<>(
				function, "echo").type(functionType);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(registration);

		FunctionInvocationWrapper lookedUpFunction = catalog.lookup("echo");
		String result = (String) lookedUpFunction.apply("{\"ricky\":{\"name\":\"ricky\"}}");
		assertThat(result).isEqualTo("{ricky=ricky}");
	}

	@Test
	public void testSCF640() {
		Echo function = new Echo();
		FunctionRegistration<Echo> registration = new FunctionRegistration<>(
				function, "echo").type(Echo.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(registration);

		FunctionInvocationWrapper lookedUpFunction = catalog.lookup("echo");
		Object result = lookedUpFunction.apply("{\"HELLO\":\"WORLD\"}");
		assertThat(result).isNotInstanceOf(Message.class);
		assertThat(result).isEqualTo("{\"HELLO\":\"WORLD\"}");
	}

	@ParameterizedTest
	@ValueSource(strings = {"[hello", "hello]", "[hello]"})
	void textContentTypeWithValueWrappedBracketsIsOk(String inputMessagePayloadValue) {
		var catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter, new JacksonMapper(new ObjectMapper()));
		catalog.register(new FunctionRegistration<>(new Echo(), "echo").type(Echo.class));
		FunctionInvocationWrapper lookedUpFunction = catalog.lookup("echo");
		var inputMessage = MessageBuilder.withPayload(inputMessagePayloadValue)
				.setHeader("contentType", "text/plain")
				.build();
		var functionResult = lookedUpFunction.apply(inputMessage);
		assertThat(functionResult).isEqualTo(inputMessagePayloadValue);
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testSCF762() {
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));

		FunctionRegistration<UpperCase> reg1 = new FunctionRegistration<>(
				new UpperCase(), "uppercase").type(UpperCase.class);
		catalog.register(reg1);
		//
		FunctionRegistration<UpperCaseMessage> reg2 = new FunctionRegistration<>(
				new UpperCaseMessage(), "uppercaseMessage").type(UpperCaseMessage.class);
		catalog.register(reg2);
		//
		FunctionRegistration<StringArrayFunction> reg3 = new FunctionRegistration<>(
				new StringArrayFunction(), "stringArray").type(StringArrayFunction.class);
		catalog.register(reg3);
		//
		FunctionRegistration<TypelessFunction> reg4 = new FunctionRegistration<>(
				new TypelessFunction(), "typeless").type(TypelessFunction.class);
		catalog.register(reg4);
		//
		FunctionRegistration<ByteArrayFunction> reg5 = new FunctionRegistration<>(
				new ByteArrayFunction(), "typeless").type(ByteArrayFunction.class);
		catalog.register(reg5);
		//
		FunctionRegistration<StringListFunction> reg6 = new FunctionRegistration<>(
				new StringListFunction(), "stringList").type(StringListFunction.class);
		catalog.register(reg6);

		Message<String> collectionMessage = MessageBuilder.withPayload("[\"ricky\", \"julien\", \"bubbles\"]").build();
		Message<String> singleValueMessage = MessageBuilder.withPayload("\"ricky\"").build();

		FunctionInvocationWrapper lookedUpFunction = catalog.lookup("uppercase", "application/json");
		Object result = lookedUpFunction.apply(singleValueMessage);
		assertThat(result).isInstanceOf(Message.class);
		assertThat(((Message<byte[]>) result).getPayload()).isEqualTo("\"RICKY\"".getBytes());

		result = lookedUpFunction.apply(collectionMessage);
		assertThat(result).isInstanceOf(Flux.class);
		List<Message<byte[]>> collectionIfResults = Flux.from((Publisher<Message<byte[]>>) result).collectList().block();
		assertThat(collectionIfResults.size()).isEqualTo(3);
		assertThat(collectionIfResults.get(0).getPayload()).isEqualTo("\"RICKY\"".getBytes());
		assertThat(collectionIfResults.get(1).getPayload()).isEqualTo("\"JULIEN\"".getBytes());

		lookedUpFunction = catalog.lookup("typeless", "application/json");
		result = lookedUpFunction.apply(singleValueMessage);
		assertThat(result).isInstanceOf(Message.class);
		assertThat(((Message<byte[]>) result).getPayload()).isEqualTo("\"ricky\"".getBytes());

		result = lookedUpFunction.apply(collectionMessage);
		assertThat(result).isInstanceOf(Message.class);
		assertThat(((Message<byte[]>) result).getPayload()).isEqualTo("[\"ricky\", \"julien\", \"bubbles\"]".getBytes());


		lookedUpFunction = catalog.lookup("stringArray", "application/json");
		result = lookedUpFunction.apply(singleValueMessage);
		assertThat(result).isInstanceOf(Message.class);
		assertThat(((Message<byte[]>) result).getPayload()).isEqualTo("[\"ricky\"]".getBytes());

//		result = lookedUpFunction.apply(collectionMessage);
//		assertThat(result).isInstanceOf(Message.class);
//		assertThat(((Message<byte[]>) result).getPayload()).isEqualTo("[ricky, julien, bubbles]".getBytes());


		lookedUpFunction = catalog.lookup("stringList", "application/json");
		result = lookedUpFunction.apply(singleValueMessage);
		assertThat(result).isInstanceOf(Message.class);
		assertThat(((Message<byte[]>) result).getPayload()).isEqualTo("[\"ricky\"]".getBytes());

//		result = lookedUpFunction.apply(collectionMessage);
//		assertThat(result).isInstanceOf(Message.class);
//		System.out.println(new String(((Message<byte[]>) result).getPayload()));
//		assertThat(((Message<byte[]>) result).getPayload()).isEqualTo("[ricky, julien, bubbles]".getBytes());

	}

	@SuppressWarnings("unchecked")
	@Test
	public void testSCF588() {

		UpperCase function = new UpperCase();
		FunctionRegistration<UpperCase> registration = new FunctionRegistration<>(
				function, "foo").type(UppercaseFunction.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(registration);

		FunctionInvocationWrapper lookedUpFunction = catalog.lookup("uppercase");
		Message<String> message = MessageBuilder.withPayload("hello")
				.setHeader("lambda-runtime-aws-request-id", UUID.randomUUID())
				.build();
		Object result = lookedUpFunction.apply(message);
		assertThat(result).isInstanceOf(Message.class);
		assertThat(((Message<String>) result).getPayload()).isEqualTo("HELLO");
	}

	@Test
	public void testFunctionLookup() {

		TestFunction function = new TestFunction();
		FunctionRegistration<TestFunction> registration = new FunctionRegistration<>(
				function, "foo").type(TestFunction.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(registration);

		//FunctionInvocationWrapper lookedUpFunction = catalog.lookup("hello");
		FunctionInvocationWrapper lookedUpFunction = catalog.lookup("hello");
		assertThat(lookedUpFunction).isNotNull(); // because we only have one and can look it up with any name
		FunctionRegistration<TestFunction> registration2 = new FunctionRegistration<>(
				function, "foo2").type(TestFunction.class);
		catalog.register(registration2);
		lookedUpFunction = catalog.lookup("hello");
		assertThat(lookedUpFunction).isNull();
	}

	@Test
	public void testSingleFunctionDoesNotCorruptComposedFunctioin() {
		FunctionRegistration<UpperCase> upperCaseRegistration = new FunctionRegistration<>(
				new UpperCase(), "uppercase").type(UpperCase.class);
		FunctionRegistration<Reverse> reverseRegistration = new FunctionRegistration<>(
				new Reverse(), "reverse").type(Reverse.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(upperCaseRegistration);
		catalog.register(reverseRegistration);

		FunctionInvocationWrapper lookedUpFunction = catalog
				.lookup("uppercase|reverse");
		assertThat(lookedUpFunction).isNotNull();

		FunctionInvocationWrapper uppercase = catalog
				.lookup("uppercase");

		assertThat(uppercase.isSkipOutputConversion()).isFalse();
	}

	@Test
	public void testCompositionWithItself() {
		FunctionRegistration<UpperCase> upperCaseRegistration = new FunctionRegistration<>(
				new UpperCase(), "uppercase").type(UpperCase.class);

		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(upperCaseRegistration);

		try {
			catalog.lookup("uppercase|uppercase");
			fail();
		}
		catch (Exception e) {
			// TODO: handle exception
		}
	}

	@Test
	public void testFunctionComposition() {
		FunctionRegistration<UpperCase> upperCaseRegistration = new FunctionRegistration<>(
				new UpperCase(), "uppercase").type(UpperCase.class);
		FunctionRegistration<Reverse> reverseRegistration = new FunctionRegistration<>(
				new Reverse(), "reverse").type(Reverse.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(upperCaseRegistration);
		catalog.register(reverseRegistration);

		Function<Flux<String>, Flux<String>> lookedUpFunction = catalog
				.lookup("uppercase|reverse");
		assertThat(lookedUpFunction).isNotNull();
	}

	@Test
	@Disabled
	public void testFunctionCompositionImplicit() {
		FunctionRegistration<Words> wordsRegistration = new FunctionRegistration<>(
				new Words(), "words").type(Words.class);
		FunctionRegistration<Reverse> reverseRegistration = new FunctionRegistration<>(
				new Reverse(), "reverse").type(Reverse.class);
		FunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(wordsRegistration);
		catalog.register(reverseRegistration);

		// There's only one function, we should be able to leave that blank
		Supplier<String> lookedUpFunction = catalog.lookup("words|");

		assertThat(lookedUpFunction).isNotNull();
		assertThat(lookedUpFunction.get()).isEqualTo("olleh");
	}

	@Test
	@Disabled
	public void testFunctionCompletelyImplicitComposition() {
		FunctionRegistration<Words> wordsRegistration = new FunctionRegistration<>(
				new Words(), "words").type(Words.class);
		FunctionRegistration<Reverse> reverseRegistration = new FunctionRegistration<>(
				new Reverse(), "reverse").type(Reverse.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(wordsRegistration);
		catalog.register(reverseRegistration);

		// There's only one function, we should be able to leave that blank
		Supplier<Flux<String>> lookedUpFunction = catalog.lookup("|");

		assertThat(lookedUpFunction).isNotNull();
		assertThat(lookedUpFunction.get().blockFirst()).isEqualTo("olleh");
	}

	@Test
	public void testFunctionCompositionExplicit() {
		FunctionRegistration<Words> wordsRegistration = new FunctionRegistration<>(
				new Words(), "words").type(Words.class);
		FunctionRegistration<Reverse> reverseRegistration = new FunctionRegistration<>(
				new Reverse(), "reverse").type(Reverse.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(wordsRegistration);
		catalog.register(reverseRegistration);

		Supplier<String> lookedUpFunction = catalog.lookup("words|reverse");

		assertThat(lookedUpFunction).isNotNull();
		assertThat(lookedUpFunction.get()).isEqualTo("olleh");
	}

	@Test
	public void testFunctionCompositionWithMessages() {
		FunctionRegistration<UpperCaseMessage> upperCaseRegistration = new FunctionRegistration<>(
				new UpperCaseMessage(), "uppercase")
						.type(UpperCaseMessage.class);
		FunctionRegistration<ReverseMessage> reverseRegistration = new FunctionRegistration<>(
				new ReverseMessage(), "reverse")
						.type(ReverseMessage.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(upperCaseRegistration);
		catalog.register(reverseRegistration);

		Function<Flux<Message<String>>, Flux<Message<String>>> lookedUpFunction = catalog
				.lookup("uppercase|reverse");

		assertThat(lookedUpFunction).isNotNull();
		assertThat(lookedUpFunction
				.apply(Flux.just(MessageBuilder.withPayload("star").build())).blockFirst()
				.getPayload()).isEqualTo("RATS");
	}

	@Test
	public void testFunctionCompositionMixedMessages() {
		FunctionRegistration<UpperCaseMessage> upperCaseRegistration = new FunctionRegistration<>(
				new UpperCaseMessage(), "uppercase")
						.type(UpperCaseMessage.class);
		FunctionRegistration<Reverse> reverseRegistration = new FunctionRegistration<>(
				new Reverse(), "reverse").type(Reverse.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(upperCaseRegistration);
		catalog.register(reverseRegistration);

		Function<Message<String>, String> lookedUpFunction = catalog
				.lookup("uppercase|reverse");

		assertThat(lookedUpFunction).isNotNull();
		String result = lookedUpFunction.apply(MessageBuilder.withPayload("star").setHeader("foo", "bar").build());
		assertThat(result).isEqualTo("RATS");
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	@Test
	public void testReactiveFunctionMessages() {
		FunctionRegistration<ReactiveFunction> registration = new FunctionRegistration<>(new ReactiveFunction(), "reactive")
			.type(ReactiveFunction.class);

		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(registration);

		Function lookedUpFunction = catalog.lookup("reactive");

		assertThat(lookedUpFunction).isNotNull();
		Flux<List<String>> result = (Flux<List<String>>) lookedUpFunction
			.apply(Flux.just(MessageBuilder
				.withPayload("[{\"name\":\"item1\"},{\"name\":\"item2\"}]")
				.setHeader(MessageHeaders.CONTENT_TYPE, "application/json")
				.build()
			));

		List<String> blockFirst = result.blockFirst();
		Assertions.assertThatIterable(blockFirst).isEqualTo(Arrays.asList("item1", "item2"));
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	@Test
	public void testWithCustomMessageConverter() {
		FunctionCatalog catalog = this.configureCatalog(CustomConverterConfiguration.class);
		Function function = catalog.lookup("func");
		Object result = function.apply(MessageBuilder.withPayload("Jim Lahey").setHeader(MessageHeaders.CONTENT_TYPE, "text/person").build());
		assertThat(result).isEqualTo("Jim Lahey");
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	@Test
	public void lookup() {
		SimpleFunctionRegistry functionRegistry = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		FunctionInvocationWrapper function = functionRegistry.lookup("uppercase");
		assertThat(function).isNull();

		Function userFunction = uppercase();
		FunctionRegistration functionRegistration = new FunctionRegistration(userFunction, "uppercase")
				.type(FunctionTypeUtils.functionType(String.class, String.class));
		functionRegistry.register(functionRegistration);

		function = functionRegistry.lookup("uppercase");
		assertThat(function).isNotNull();
	}


	@SuppressWarnings({ "rawtypes", "unchecked" })
	@Test
	public void lookupDefaultName() {
		SimpleFunctionRegistry functionRegistry = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		Function userFunction = uppercase();
		FunctionRegistration functionRegistration = new FunctionRegistration(userFunction, "uppercase")
				.type(FunctionTypeUtils.functionType(String.class, String.class));
		functionRegistry.register(functionRegistration);

		FunctionInvocationWrapper function = functionRegistry.lookup("");
		assertThat(function).isNotNull();
	}

	@SuppressWarnings({ "unchecked", "rawtypes" })
	@Test
	public void lookupWithCompositionFunctionAndConsumer() {
		SimpleFunctionRegistry functionRegistry = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));

		Object userFunction = uppercase();
		FunctionRegistration functionRegistration = new FunctionRegistration(userFunction, "uppercase")
				.type(FunctionTypeUtils.functionType(String.class, String.class));
		functionRegistry.register(functionRegistration);

		userFunction = consumer();
		functionRegistration = new FunctionRegistration(userFunction, "consumer")
				.type(ResolvableType.forClassWithGenerics(Consumer.class, Integer.class).getType());
		functionRegistry.register(functionRegistration);

		FunctionInvocationWrapper functionWrapper = functionRegistry.lookup("uppercase|consumer");

		functionWrapper.apply("123");
	}

	@SuppressWarnings({ "unchecked", "rawtypes" })
	@Test
	public void lookupWithReactiveConsumer() {
		SimpleFunctionRegistry functionRegistry = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));

		Object userFunction = reactiveConsumer();

		FunctionRegistration functionRegistration = new FunctionRegistration(userFunction, "reactiveConsumer")
				.type(ResolvableType.forClassWithGenerics(Consumer.class, ResolvableType.forClassWithGenerics(Flux.class, Integer.class)).getType());
		functionRegistry.register(functionRegistration);

		FunctionInvocationWrapper functionWrapper = functionRegistry.lookup("reactiveConsumer");

		functionWrapper.apply("123");
	}

	@Test
	public void testHeaderEnricherFunction() {
		FunctionRegistration<HeaderEnricherFunction> registration =
			new FunctionRegistration<>(new HeaderEnricherFunction(), "headerEnricher")
				.type(HeaderEnricherFunction.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
			new JacksonMapper(new ObjectMapper()));
		catalog.register(registration);
		Function<Message<?>, Message<?>> function = catalog.lookup("headerEnricher");
		Message<?> message =
			function.apply(MessageBuilder.withPayload("hello").setHeader("original", "originalValue")
				.build());
		assertThat(message.getHeaders().get("original")).isEqualTo("newValue");
	}

	@Test
	public void testReactiveMonoSupplier() {
		FunctionRegistration<ReactiveMonoGreeter> registration = new FunctionRegistration<>(new ReactiveMonoGreeter(),
				"greeter").type(ReactiveMonoGreeter.class);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new JacksonMapper(new ObjectMapper()));
		catalog.register(registration);
		FunctionInvocationWrapper function = catalog.lookup("greeter");
		assertThat(FunctionTypeUtils.isMono(function.getOutputType()));
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	@Test
	public void testHeaderPropagationInComposedFunction() {
		FunctionCatalog catalog = this.configureCatalog(GH_1063_Configuration.class);
		Consumer function = catalog.lookup("uppercase|reverse|print");
		function.accept("hello");
	}

	@Test
	public void testFunctionCompositionWithReactiveSupplierAndConsumer() {
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
			new JacksonMapper(new ObjectMapper()));

		Object reactiveFunc = reactiveFluxSupplier();
		FunctionRegistration<?> functionRegistration = new FunctionRegistration<>(reactiveFunc, "reactiveFluxSupplier")
			.type(ResolvableType.forClassWithGenerics(
				Supplier.class, ResolvableType.forClassWithGenerics(Flux.class, String.class)).getType());
		catalog.register(functionRegistration);

		reactiveFunc = reactiveFluxConsumer();
		functionRegistration = new FunctionRegistration<>(reactiveFunc, "reactiveFluxConsumer")
			.type(ResolvableType.forClassWithGenerics(
				Consumer.class, ResolvableType.forClassWithGenerics(Flux.class, String.class)).getType());
		catalog.register(functionRegistration);

		FunctionInvocationWrapper lookedUpFunction = catalog
			.lookup("reactiveFluxSupplier|reactiveFluxConsumer");

		assertThat(lookedUpFunction).isNotNull();
		lookedUpFunction.apply(null);
		assertThat(consumerDowncounter.get()).isZero();
	}

	@Test
	void biConsumerUserFunctionTypeIsKnownInFunctionInvocationWrapper() {
		BiConsumer<Object, Object> testBiConsumer = (a, b) -> { };
		Function<Object, Object> wrappedFunction = x -> {
			testBiConsumer.accept(null, null);
			return null;
		};
		FunctionRegistration<Function<Object, Object>> registration = new FunctionRegistration<>(
			wrappedFunction, "functionWrappingBiConsumer").type(Function.class);
		registration.setUserFunction(testBiConsumer);
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
			new JacksonMapper(new ObjectMapper()));
		catalog.register(registration);

		FunctionInvocationWrapper functionInvocationWrapper = catalog.lookup("functionWrappingBiConsumer");

		assertThat(functionInvocationWrapper.isWrappedBiConsumer()).isTrue();
	}

	public Function<String, String> uppercase() {
		return v -> v.toUpperCase(Locale.ROOT);
	}


	public Function<Object, Integer> hash() {
		return Object::hashCode;
	}

	public Supplier<Integer> supplier() {
		return () -> 4;
	}

	public Consumer<Integer> consumer() {
		return System.out::println;
	}

	public Consumer<Flux<Integer>> reactiveConsumer() {
		return flux -> flux.subscribe(System.out::println);
	}

	private final AtomicInteger consumerDowncounter = new AtomicInteger(10);

	public Supplier<Flux<String>> reactiveFluxSupplier() {
		return () -> Flux.fromStream(
			IntStream.range(0, consumerDowncounter.get()).boxed().map(i -> Integer.toString(i))
		);
	}

	public Consumer<Flux<String>> reactiveFluxConsumer() {
		return flux -> flux.subscribe(v -> consumerDowncounter.decrementAndGet());
	}

	private FunctionCatalog configureCatalog(Class<?>... configClass) {
		ApplicationContext context = new SpringApplicationBuilder(configClass)
				.run("--logging.level.org.springframework.cloud.function=DEBUG",
						"--spring.main.lazy-initialization=true");
		FunctionCatalog catalog = context.getBean(FunctionCatalog.class);
		return catalog;
	}

	@Test
	@SuppressWarnings({ "unchecked", "rawtypes" })
	public void testNonListOutputCollectionOfNonComparableValuesKeepsItsOrder() {
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new GsonMapper(new Gson()));
		Function<String, Message<String>> function = v -> MessageBuilder.withPayload(v).build();
		catalog.register(new FunctionRegistration<>(function, "function")
				.type(ResolvableType.forClassWithGenerics(Function.class, ResolvableType.forClass(String.class),
						ResolvableType.forClassWithGenerics(Message.class, String.class)).getType()));
		FunctionInvocationWrapper wrapper = catalog.lookup("function");

		Collection<Object> output = new java.util.LinkedHashSet<>();
		output.add(MessageBuilder.withPayload("b").build());
		output.add(MessageBuilder.withPayload("a").build());
		output.add(MessageBuilder.withPayload("c").build());

		Object result = ReflectionTestUtils.invokeMethod(wrapper, "convertMultipleOutputValuesIfNecessary", output,
				new String[] {"application/json"});

		assertThat(result).isInstanceOf(java.util.Set.class);
		assertThat(((Collection<Message<?>>) result).stream().map(m -> new String((byte[]) m.getPayload())))
				.containsExactly("\"b\"", "\"a\"", "\"c\"");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	public void testConsumerFailureAfterPublisherSupplierIsLogged(CapturedOutput output) {
		SimpleFunctionRegistry catalog = new SimpleFunctionRegistry(this.conversionService, this.messageConverter,
				new GsonMapper(new Gson()));
		Supplier<Flux<String>> supplier = () -> Flux.just("a", "b");
		catalog.register(new FunctionRegistration<>(supplier, "supplier")
				.type(ResolvableType.forClassWithGenerics(Supplier.class,
						ResolvableType.forClassWithGenerics(Flux.class, String.class)).getType()));
		List<String> consumed = new ArrayList<>();
		Consumer<String> consumer = v -> {
			consumed.add(v);
			throw new IllegalStateException("boom " + v);
		};
		catalog.register(new FunctionRegistration<>(consumer, "consumer")
				.type(ResolvableType.forClassWithGenerics(Consumer.class, String.class).getType()));

		FunctionInvocationWrapper composed = catalog.lookup("supplier|consumer");
		composed.apply(null);

		// the failure is handled and logged, and the stream is cancelled after the first failure
		assertThat(consumed).containsExactly("a");
		assertThat(output).contains("Consumer failed to process a value");
	}

	@EnableAutoConfiguration
	private static final class CustomConverterConfiguration {
		@Bean
		public MessageConverter stringToPersonConverter() {
			return new AbstractMessageConverter(MimeType.valueOf("text/person")) {
				@Override
				protected Object convertFromInternal(Message<?> message, Class<?> targetClass, @Nullable Object conversionHint) {
					String payload =  message.getPayload() instanceof byte[] ? new String((byte[]) message.getPayload()) : (String) message.getPayload();
					Person person = new Person();
					person.setName(payload);
					return person;
				}

				@Override
				protected boolean canConvertFrom(Message<?> message, @Nullable Class<?> targetClass) {
					return supportsMimeType(message.getHeaders()) && Person.class.isAssignableFrom(targetClass) && (
							message.getPayload() instanceof String || message.getPayload() instanceof byte[]);
				}

				@Override
				public Object convertToInternal(Object rawPayload, MessageHeaders headers, Object conversionHint) {
					return rawPayload.toString();
				}

				@Override
				protected boolean canConvertTo(Object payload, @Nullable MessageHeaders headers) {
					return true;
				}

				@Override
				protected boolean supports(Class<?> clazz) {
					throw new UnsupportedOperationException();
				}
			};
		}

		@Bean
		public Function<Person, String> func() {
			return Person::getName;
		}
	}

	public static final class Person {
		private String name;

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		@Override
		public String toString() {
			return this.name;
		}
	}

	private static final class Words implements Supplier<String> {

		@Override
		public String get() {
			return "hello";
		}

	}

	private static final class UpperCase implements Function<String, String> {

		@Override
		public String apply(String t) {
			return t.toUpperCase(Locale.ROOT);
		}

	}

	private static final class Echo implements Function<Object, Object> {

		@Override
		public Object apply(Object t) {
			return t;
		}

	}

	private static final class ConsumePerson implements Consumer<Person> {
		@Override
		public void accept(Person person) {
			fail("function must not be invoked when conversion fails");
		}
	}

	private static final class ConsumeMessage implements Consumer<Message<Object>> {
		private volatile Message<Object> received;

		@Override
		public void accept(Message<Object> message) {
			this.received = message;
		}
	}

	private static final class UpperCaseMessage
			implements Function<Message<String>, Message<String>> {
		@Override
		public Message<String> apply(Message<String> t) {
			return MessageBuilder.withPayload(t.getPayload().toUpperCase(Locale.ROOT))
					.copyHeaders(t.getHeaders()).build();
		}

	}

	private static final class Reverse implements Function<String, String> {

		@Override
		public String apply(String t) {
			return new StringBuilder(t).reverse().toString();
		}

	}

	private static final class ReverseMessage
			implements Function<Message<String>, Message<String>> {

		@Override
		public Message<String> apply(Message<String> t) {
			return MessageBuilder
					.withPayload(new StringBuilder(t.getPayload()).reverse().toString())
					.copyHeaders(t.getHeaders()).build();
		}

	}

	private static final class TestFunction implements Function<Integer, String> {

		@Override
		public String apply(Integer t) {
			return "i=" + t;
		}

	}

	private static final class ReactiveFunction implements Function<Flux<Message<List<Person>>>, Flux<List<String>>> {

		@Override
		public Flux<List<String>> apply(Flux<Message<List<Person>>> listFlux) {
			return listFlux
				.map(Message::getPayload)
				.map(lst -> lst.stream().map(Person::getName).collect(Collectors.toList()));
		}
	}

	private static final class ReactiveMonoGreeter implements Supplier<Mono<Message<String>>> {

		@Override
		public Mono<Message<String>> get() {
			return Mono.just(MessageBuilder.withPayload("hello").build());
		}

	}

	private static final class HeaderEnricherFunction implements Function<Message<?>, Message<?>> {

		@Override
		public Message<?> apply(Message<?> message) {
			return MessageBuilder.withPayload(message.getPayload()).setHeader("original", "newValue")
				.build();
		}
	}

	private static final class StringArrayFunction implements Function<String[], String> {
		@Override
		public String apply(String[] t) {
			return Arrays.asList(t).toString();
		}
	}

	private static final class StringListFunction implements Function<List<String>, String> {
		@Override
		public String apply(List<String> t) {
			return t.toString();
		}
	}

	private static final class TypelessFunction implements Function<Object, String> {
		@Override
		public String apply(Object t) {
			return t.toString();
		}
	}

	private static final class ByteArrayFunction implements Function<byte[], String> {
		@Override
		public String apply(byte[] t) {
			return new String(t);
		}
	}

	@EnableAutoConfiguration
	@Configuration
	public static class GH_1063_Configuration {

		@Bean
		Function<String, Message<String>> uppercase() {
			return input -> MessageBuilder.withPayload(input).setHeader("FOO", "BAR").build();
		}

		@Bean
		Function<String, String> reverse() {
			return payload -> new StringBuilder(payload).reverse().toString();
		}

		@Bean
		Consumer<Message<String>> print() {
			return msg -> assertThat(msg.getHeaders().get("FOO")).isEqualTo("BAR");
		}
	}

}
