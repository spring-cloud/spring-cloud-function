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

import java.util.function.Function;

import org.junit.jupiter.api.Test;

import org.springframework.aot.generate.GenerationContext;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.TypeReference;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class FunctionTypeProcessorTests {

	@Test
	void skipsUnknownBeanTypeAndRegistersKnownFunctionHints() {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerBeanDefinition("unknownType", new RootBeanDefinition(UnknownTypeFactoryBean.class));
		beanFactory.registerSingleton("unknownType", new UnknownTypeFactoryBean());
		beanFactory.registerBeanDefinition("knownFunction", new RootBeanDefinition(KnownFunction.class));
		assertThat(beanFactory.getType("unknownType")).isNull();

		var contribution = new FunctionTypeProcessor().processAheadOfTime(beanFactory);
		RuntimeHints runtimeHints = new RuntimeHints();
		GenerationContext generationContext = mock(GenerationContext.class);
		given(generationContext.getRuntimeHints()).willReturn(runtimeHints);
		contribution.applyTo(generationContext, null);

		assertThat(runtimeHints.reflection().getTypeHint(Payload.class)).isNotNull();
	}

	@Test
	void doesNotRegisterHintsForUnrelatedBootTypes() {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerBeanDefinition("knownFunction", new RootBeanDefinition(KnownFunction.class));

		var contribution = new FunctionTypeProcessor().processAheadOfTime(beanFactory);
		RuntimeHints runtimeHints = new RuntimeHints();
		GenerationContext generationContext = mock(GenerationContext.class);
		given(generationContext.getRuntimeHints()).willReturn(runtimeHints);
		contribution.applyTo(generationContext, null);

		// Spring Boot registers these itself when ServerProperties is bound
		assertThat(runtimeHints.reflection().getTypeHint(TypeReference.of("org.springframework.boot.web.server.Ssl"))).isNull();
		assertThat(runtimeHints.reflection()
			.getTypeHint(TypeReference.of("org.springframework.boot.web.server.Ssl$ServerNameSslBundle"))).isNull();
	}

	private static final class UnknownTypeFactoryBean implements FactoryBean<Object> {

		@Override
		public Object getObject() {
			throw new AssertionError("AOT processing must not create the bean");
		}

		@Override
		public Class<?> getObjectType() {
			return null;
		}

	}

	private static final class KnownFunction implements Function<Payload, String> {

		@Override
		public String apply(Payload payload) {
			return "";
		}

	}

	private record Payload(String value) {
	}

}
