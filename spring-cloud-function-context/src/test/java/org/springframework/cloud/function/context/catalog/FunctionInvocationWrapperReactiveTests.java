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

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;

import com.google.gson.Gson;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import org.springframework.cloud.function.context.FunctionRegistration;
import org.springframework.cloud.function.context.catalog.SimpleFunctionRegistry.FunctionInvocationWrapper;
import org.springframework.cloud.function.context.config.JsonMessageConverter;
import org.springframework.cloud.function.context.config.SmartCompositeMessageConverter;
import org.springframework.cloud.function.json.GsonMapper;
import org.springframework.cloud.function.json.JsonMapper;
import org.springframework.core.ResolvableType;
import org.springframework.core.convert.support.DefaultConversionService;
import org.springframework.kafka.support.KafkaNull;
import org.springframework.messaging.Message;
import org.springframework.messaging.converter.ByteArrayMessageConverter;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.support.MessageBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pins the behavior of {@link FunctionInvocationWrapper} for the reactive (Mono/Flux) and
 * iterable input and output combinations, so that the invocation code can be restructured safely.
 */
public class FunctionInvocationWrapperReactiveTests {

	private static final Duration TIMEOUT = Duration.ofSeconds(5);

	private SimpleFunctionRegistry catalog;

	@BeforeEach
	public void before() {
		List<MessageConverter> converters = new ArrayList<>();
		JsonMapper jsonMapper = new GsonMapper(new Gson());
		converters.add(new JsonMessageConverter(jsonMapper));
		converters.add(new ByteArrayMessageConverter());
		converters.add(new StringMessageConverter());
		this.catalog = new SimpleFunctionRegistry(new DefaultConversionService(),
				new SmartCompositeMessageConverter(converters), jsonMapper);
	}

	private FunctionInvocationWrapper register(Object function, Class<?> kind, Class<?>... generics) {
		return register(function, ResolvableType.forClassWithGenerics(kind, generics));
	}

	private FunctionInvocationWrapper register(Object function, ResolvableType type) {
		this.catalog.register(new FunctionRegistration<>(function, "target").type(type.getType()));
		return this.catalog.lookup("target");
	}

	@SuppressWarnings("unchecked")
	private static List<Object> collect(Object flux) {
		return ((Flux<Object>) flux).collectList().block(TIMEOUT);
	}

	private static ResolvableType publisherOf(Class<?> publisher, Class<?> item) {
		return ResolvableType.forClassWithGenerics(publisher, item);
	}

	@Test
	public void functionOverFluxInputReturnsFlux() {
		Function<String, String> function = value -> value.toUpperCase(Locale.ROOT);
		FunctionInvocationWrapper wrapper = register(function, Function.class, String.class, String.class);

		Object result = wrapper.apply(Flux.just("a", "b"));

		assertThat(result).isInstanceOf(Flux.class);
		assertThat(collect(result)).containsExactly("A", "B");
	}

	@Test
	public void functionOverMonoInputReturnsMono() {
		Function<String, String> function = value -> value.toUpperCase(Locale.ROOT);
		FunctionInvocationWrapper wrapper = register(function, Function.class, String.class, String.class);

		Object result = wrapper.apply(Mono.just("a"));

		assertThat(result).isInstanceOf(Mono.class);
		assertThat(((Mono<?>) result).block(TIMEOUT)).isEqualTo("A");
	}

	@Test
	public void errorFromFunctionOverFluxInputIsPropagatedToSubscriber() {
		Function<String, String> function = value -> {
			throw new IllegalStateException("boom");
		};
		FunctionInvocationWrapper wrapper = register(function, Function.class, String.class, String.class);

		Flux<?> result = (Flux<?>) wrapper.apply(Flux.just("a"));

		assertThatThrownBy(() -> result.collectList().block(TIMEOUT)).hasMessage("boom");
	}

	@Test
	public void errorFromFunctionOverMonoInputIsPropagatedToSubscriber() {
		Function<String, String> function = value -> {
			throw new IllegalStateException("boom");
		};
		FunctionInvocationWrapper wrapper = register(function, Function.class, String.class, String.class);

		Mono<?> result = (Mono<?>) wrapper.apply(Mono.just("a"));

		assertThatThrownBy(() -> result.block(TIMEOUT)).hasMessage("boom");
	}

	@Test
	public void functionReturningFluxPropagatesErrorsFromTheReturnedPublisher() {
		Function<String, Flux<String>> function = value -> Flux.error(new IllegalStateException("flux-boom"));
		FunctionInvocationWrapper fluxWrapper = register(function,
				ResolvableType.forClassWithGenerics(Function.class, ResolvableType.forClass(String.class),
						publisherOf(Flux.class, String.class)));

		Object result = fluxWrapper.apply("a");

		assertThat(result).isInstanceOf(Flux.class);
		assertThatThrownBy(() -> ((Flux<?>) result).collectList().block(TIMEOUT)).hasMessage("flux-boom");
	}

	@Test
	public void functionReturningMonoPropagatesErrorsFromTheReturnedPublisher() {
		Function<String, Mono<String>> function = value -> Mono.error(new IllegalStateException("mono-boom"));
		FunctionInvocationWrapper wrapper = register(function,
				ResolvableType.forClassWithGenerics(Function.class, ResolvableType.forClass(String.class),
						publisherOf(Mono.class, String.class)));

		Object result = wrapper.apply("a");

		assertThat(result).isInstanceOf(Mono.class);
		assertThatThrownBy(() -> ((Mono<?>) result).block(TIMEOUT)).hasMessage("mono-boom");
	}

	@Test
	public void fluxFunctionReceivesFluxInput() {
		Function<Flux<String>, Flux<String>> function = flux -> flux.map(value -> value.toUpperCase(Locale.ROOT));
		FunctionInvocationWrapper wrapper = register(function,
				ResolvableType.forClassWithGenerics(Function.class, publisherOf(Flux.class, String.class),
						publisherOf(Flux.class, String.class)));

		Object result = wrapper.apply(Flux.just("a", "b"));

		assertThat(collect(result)).containsExactly("A", "B");
	}

	@Test
	public void fluxFunctionConvertsPlainInputToFlux() {
		Function<Flux<String>, Flux<String>> function = flux -> flux.map(value -> value.toUpperCase(Locale.ROOT));
		FunctionInvocationWrapper wrapper = register(function,
				ResolvableType.forClassWithGenerics(Function.class, publisherOf(Flux.class, String.class),
						publisherOf(Flux.class, String.class)));

		Object result = wrapper.apply("a");

		assertThat(collect(result)).containsExactly("A");
	}

	@Test
	public void fluxFunctionExpandsIterableInputIntoElements() {
		Function<Flux<String>, Flux<String>> function = flux -> flux.map(value -> value.toUpperCase(Locale.ROOT));
		FunctionInvocationWrapper wrapper = register(function,
				ResolvableType.forClassWithGenerics(Function.class, publisherOf(Flux.class, String.class),
						publisherOf(Flux.class, String.class)));

		Object result = wrapper.apply(List.of("a", "b"));

		assertThat(collect(result)).containsExactly("A", "B");
	}

	@Test
	public void fluxFunctionExpandsMessageWithIterablePayloadIntoElements() {
		Function<Flux<String>, Flux<String>> function = flux -> flux.map(value -> value.toUpperCase(Locale.ROOT));
		FunctionInvocationWrapper wrapper = register(function,
				ResolvableType.forClassWithGenerics(Function.class, publisherOf(Flux.class, String.class),
						publisherOf(Flux.class, String.class)));

		Object result = wrapper.apply(MessageBuilder.withPayload(List.of("a", "b")).build());

		assertThat(collect(result)).containsExactly("A", "B");
	}

	@Test
	public void fluxFunctionTreatsNullInputAsEmptyFlux() {
		Function<Flux<String>, Flux<String>> function = flux -> flux.map(value -> value.toUpperCase(Locale.ROOT));
		FunctionInvocationWrapper wrapper = register(function,
				ResolvableType.forClassWithGenerics(Function.class, publisherOf(Flux.class, String.class),
						publisherOf(Flux.class, String.class)));

		Object result = wrapper.apply(null);

		assertThat(collect(result)).isEmpty();
	}

	@Test
	public void monoFunctionConvertsPlainAndNullInput() {
		Function<Mono<String>, Mono<String>> function = mono -> mono.map(value -> value.toUpperCase(Locale.ROOT));
		FunctionInvocationWrapper wrapper = register(function,
				ResolvableType.forClassWithGenerics(Function.class, publisherOf(Mono.class, String.class),
						publisherOf(Mono.class, String.class)));

		assertThat(((Mono<?>) wrapper.apply("a")).block(TIMEOUT)).isEqualTo("A");
		assertThat(((Mono<?>) wrapper.apply(null)).block(TIMEOUT)).isNull();
		assertThat(((Mono<?>) wrapper.apply(Mono.just("b"))).block(TIMEOUT)).isEqualTo("B");
	}

	@Test
	public void plainFunctionIteratesOverIterableInput() {
		Function<String, String> function = value -> value.toUpperCase(Locale.ROOT);
		FunctionInvocationWrapper wrapper = register(function, Function.class, String.class, String.class);

		Object result = wrapper.apply(List.of("a", "b"));

		assertThat(result).isInstanceOf(Flux.class);
		assertThat(collect(result)).containsExactly("A", "B");
	}

	@Test
	public void kafkaNullIsPassedToFunctionAsNullForObjectAndMessageInputTypes() {
		Function<Object, String> objectFunction = value -> value == null ? "was-null" : "was-not-null";
		FunctionInvocationWrapper objectWrapper = register(objectFunction, Function.class, Object.class, String.class);
		assertThat(objectWrapper.apply(KafkaNull.INSTANCE)).isEqualTo("was-null");
		assertThat(objectWrapper.apply(MessageBuilder.withPayload(KafkaNull.INSTANCE).build())).isEqualTo("was-null");

		Function<Message<?>, String> messageFunction = value -> value == null ? "was-null" : "was-not-null";
		FunctionInvocationWrapper messageWrapper = register(messageFunction, ResolvableType.forClassWithGenerics(
				Function.class, ResolvableType.forClassWithGenerics(Message.class, Object.class),
				ResolvableType.forClass(String.class)));
		assertThat(messageWrapper.apply(MessageBuilder.withPayload(KafkaNull.INSTANCE).build())).isEqualTo("was-null");
	}

	@Test
	public void consumerOverFluxInputConsumesAllElements() {
		List<String> consumed = new CopyOnWriteArrayList<>();
		Consumer<String> consumer = consumed::add;
		FunctionInvocationWrapper wrapper = register(consumer, Consumer.class, String.class);

		Object result = wrapper.apply(Flux.just("a", "b"));

		assertThat(result).isInstanceOf(Mono.class);
		((Mono<?>) result).block(TIMEOUT);
		assertThat(consumed).containsExactly("a", "b");
	}

	@Test
	public void consumerOverMonoInputConsumesTheElement() {
		List<String> consumed = new CopyOnWriteArrayList<>();
		Consumer<String> consumer = consumed::add;
		FunctionInvocationWrapper wrapper = register(consumer, Consumer.class, String.class);

		Object result = wrapper.apply(Mono.just("a"));

		assertThat(result).isInstanceOf(Mono.class);
		((Mono<?>) result).block(TIMEOUT);
		assertThat(consumed).containsExactly("a");
	}

	@Test
	public void plainConsumerConsumesPlainInput() {
		List<String> consumed = new CopyOnWriteArrayList<>();
		Consumer<String> consumer = consumed::add;
		FunctionInvocationWrapper wrapper = register(consumer, Consumer.class, String.class);

		wrapper.accept("a");

		assertThat(consumed).containsExactly("a");
	}

	@Test
	public void fluxConsumerReceivesFluxOfElements() {
		List<String> consumed = new CopyOnWriteArrayList<>();
		Consumer<Flux<String>> consumer = flux -> flux.subscribe(consumed::add);
		FunctionInvocationWrapper wrapper = register(consumer,
				ResolvableType.forClassWithGenerics(Consumer.class, publisherOf(Flux.class, String.class)));

		Object result = wrapper.apply(Flux.just("a", "b"));

		assertThat(result).isInstanceOf(Mono.class);
		((Mono<?>) result).block(TIMEOUT);
		assertThat(consumed).containsExactly("a", "b");
	}

	@Test
	public void monoConsumerReceivesMonoOfElement() {
		List<String> consumed = new CopyOnWriteArrayList<>();
		Consumer<Mono<String>> consumer = mono -> mono.subscribe(consumed::add);
		FunctionInvocationWrapper wrapper = register(consumer,
				ResolvableType.forClassWithGenerics(Consumer.class, publisherOf(Mono.class, String.class)));

		Object result = wrapper.apply(Mono.just("a"));

		assertThat(result).isInstanceOf(Mono.class);
		((Mono<?>) result).block(TIMEOUT);
		assertThat(consumed).containsExactly("a");
	}

}
