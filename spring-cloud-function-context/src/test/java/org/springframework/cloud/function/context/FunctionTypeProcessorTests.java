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

import org.springframework.aot.generate.ClassNameGenerator;
import org.springframework.aot.generate.DefaultGenerationContext;
import org.springframework.aot.generate.InMemoryGeneratedFiles;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.javapoet.ClassName;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class FunctionTypeProcessorTests {

	@Test
	void skipsUnknownBeanTypeAndRegistersKnownFunctionHints() {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerBeanDefinition("unknownType", new RootBeanDefinition(UnknownTypeFactoryBean.class));
		beanFactory.registerSingleton("unknownType", new UnknownTypeFactoryBean());
		beanFactory.registerBeanDefinition("knownFunction", new RootBeanDefinition(KnownFunction.class));
		assertNull(beanFactory.getType("unknownType"));

		var contribution = new FunctionTypeProcessor().processAheadOfTime(beanFactory);
		var generationContext = new DefaultGenerationContext(
				new ClassNameGenerator(ClassName.get(FunctionTypeProcessorTests.class)), new InMemoryGeneratedFiles());
		contribution.applyTo(generationContext, null);

		assertNotNull(generationContext.getRuntimeHints().reflection().getTypeHint(Payload.class));
	}

	private static class UnknownTypeFactoryBean implements FactoryBean<Object> {

		@Override
		public Object getObject() {
			throw new AssertionError("AOT processing must not create the bean");
		}

		@Override
		public Class<?> getObjectType() {
			return null;
		}

	}

	private static class KnownFunction implements Function<Payload, String> {

		@Override
		public String apply(Payload payload) {
			return "";
		}

	}

	private record Payload(String value) {
	}

}
