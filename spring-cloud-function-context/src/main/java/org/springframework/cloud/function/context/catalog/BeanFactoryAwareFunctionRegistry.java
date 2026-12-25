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

package org.springframework.cloud.function.context.catalog;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.aopalliance.intercept.MethodInterceptor;

import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.NoUniqueBeanDefinitionException;
import org.springframework.beans.factory.annotation.BeanFactoryAnnotationUtils;
import org.springframework.cloud.function.context.FunctionProperties;
import org.springframework.cloud.function.context.FunctionRegistration;
import org.springframework.cloud.function.context.FunctionRegistry;
import org.springframework.cloud.function.context.config.FunctionContextUtils;
import org.springframework.cloud.function.context.config.KotlinLambdaToFunctionAutoConfiguration;
import org.springframework.cloud.function.context.config.RoutingFunction;
import org.springframework.cloud.function.context.message.MessageUtils;
import org.springframework.cloud.function.core.FunctionInvocationHelper;
import org.springframework.cloud.function.json.JsonMapper;
import org.springframework.cloud.function.utils.KotlinUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Description;
import org.springframework.core.ResolvableType;
import org.springframework.core.convert.ConversionService;
import org.springframework.lang.Nullable;
import org.springframework.messaging.Message;
import org.springframework.messaging.converter.CompositeMessageConverter;
import org.springframework.util.Assert;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

/**
 * Implementation of {@link FunctionRegistry} capable of discovering functions in {@link BeanFactory}.
 *
 * @author Oleg Zhurakousky
 * @author Soby Chacko
 * @author Roman Akentev
 * @author Chetan Marisetty
 */
public class BeanFactoryAwareFunctionRegistry extends SimpleFunctionRegistry implements ApplicationContextAware {

	private ConfigurableApplicationContext applicationContext;

	private final Object lookupLock = new Object();

	public BeanFactoryAwareFunctionRegistry(ConversionService conversionService, CompositeMessageConverter messageConverter,
			JsonMapper jsonMapper, @Nullable FunctionProperties functionProperties, @Nullable FunctionInvocationHelper<Message<?>> functionInvocationHelper) {
		super(conversionService, messageConverter, jsonMapper, functionProperties, functionInvocationHelper);
	}

	public BeanFactoryAwareFunctionRegistry(ConversionService conversionService, CompositeMessageConverter messageConverter,
			JsonMapper jsonMapper, @Nullable FunctionProperties functionProperties, @Nullable FunctionInvocationHelper<Message<?>> functionInvocationHelper,
			int wrappedFunctionDefinitionsCacheSize) {
		super(conversionService, messageConverter, jsonMapper, functionProperties, functionInvocationHelper, wrappedFunctionDefinitionsCacheSize);
	}

	@Override
	public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
		Assert.isInstanceOf(ConfigurableApplicationContext.class, applicationContext,
				"'applicationContext' must be an instance of ConfigurableApplicationContext");
		this.applicationContext = (ConfigurableApplicationContext) applicationContext;
	}

	/*
	 * Basically gives an approximation only including function registrations and SFC.
	 * Excludes possible POJOs that can be treated as functions
	 */
	@Override
	public int size() {
		return this.applicationContext.getBeanNamesForType(Supplier.class).length
				+ this.applicationContext.getBeanNamesForType(Function.class).length
				+ this.applicationContext.getBeanNamesForType(Consumer.class).length
				+ this.applicationContext.getBeanNamesForType(BiFunction.class).length // missing
				+ this.applicationContext.getBeanNamesForType(BiConsumer.class).length // missing
				+ super.size();
	}

	/*
	 * Doesn't account for POJO so we really don't know until it's been lookedup
	 */
	@Override
	public Set<String> getNames(Class<?> type) {
		Set<String> registeredNames = super.getNames(type);
		if (type == null) {
			registeredNames
				.addAll(Arrays.asList(this.applicationContext.getBeanNamesForType(Function.class)));
			registeredNames
				.addAll(Arrays.asList(this.applicationContext.getBeanNamesForType(Supplier.class)));
			registeredNames
				.addAll(Arrays.asList(this.applicationContext.getBeanNamesForType(Consumer.class)));
			registeredNames
				.addAll(Arrays.asList(this.applicationContext.getBeanNamesForType(BiFunction.class)));
			registeredNames
				.addAll(Arrays.asList(this.applicationContext.getBeanNamesForType(BiConsumer.class)));
			registeredNames
				.addAll(Arrays.asList(this.applicationContext.getBeanNamesForType(FunctionRegistration.class)));
		}
		else {
			registeredNames.addAll(Arrays.asList(this.applicationContext.getBeanNamesForType(type)));
		}
		// Filter before default-function selection, not just during registration.
		registeredNames.removeIf(name -> !isFunctionDefinitionEligible(name));
		return registeredNames;
	}

	/*
	 * Bean-defined functions are only registered on first lookup, so discover the function
	 * on demand when it is not registered yet.
	 */
	@Override
	@Nullable
	public FunctionRegistration<?> getRegistration(String functionName) {
		FunctionRegistration<?> registration = super.getRegistration(functionName);
		if (registration == null && StringUtils.hasText(functionName) && !functionName.contains("|")
				&& !functionName.contains(",") && isFunctionDefinitionEligible(functionName)) {
			this.lookup(functionName);
			registration = super.getRegistration(functionName);
		}
		return registration;
	}

	@Override
	boolean isFunctionDefinitionEligible(String functionDefinition) {
		if (!super.isFunctionDefinitionEligible(functionDefinition)) {
			return false;
		}
		for (String name : StringUtils.tokenizeToStringArray(functionDefinition, ",|")) {
			if (this.applicationContext.containsBean(name)
					&& !isFunctionTypeEligible(this.applicationContext.getBeanFactory().getType(name, false))) {
				return false;
			}
		}
		return true;
	}

	@SuppressWarnings({ "unchecked", "rawtypes" })
	@Override
	public <T> T lookup(Class<?> type, String functionDefinition, String... expectedOutputMimeTypes) {
		functionDefinition = StringUtils.hasText(functionDefinition)
				? functionDefinition
						: this.applicationContext.getEnvironment().getProperty(FunctionProperties.FUNCTION_DEFINITION, "");
		if (!isFunctionDefinitionEligible(functionDefinition)) {
			return null;
		}
		if (!this.applicationContext.containsBean(functionDefinition) || !KotlinUtils.isKotlinType(this.applicationContext.getBean(functionDefinition))) {
			functionDefinition = this.normalizeFunctionDefinition(functionDefinition);
		}
		if (!isFunctionDefinitionEligible(functionDefinition)) {
			return null;
		}
		if (!StringUtils.hasText(functionDefinition)) {
			Collection<Object> functionalBeans = this.getNames(null).stream()
					.filter(name -> !RoutingFunction.FUNCTION_NAME.equals(name))
					.filter(name -> !RoutingFunction.DEFAULT_ROUTE_HANDLER.equals(name))
					.collect(Collectors.toList());
			if (!CollectionUtils.isEmpty(functionalBeans) && functionalBeans.size() > 1) {
				logger.warn("Multiple functional beans were found " + functionalBeans + ", thus can't determine default function definition. Please "
					+ "use 'spring.cloud.function.definition' property to explicitly define it. ");
			}
		}

		FunctionInvocationWrapper function = this.doLookup(type, functionDefinition, expectedOutputMimeTypes);
		synchronized (lookupLock) {
			if (function == null) {
				Set<String> functionRegistrationNames = super.getNames(null);
				String[] functionNames = StringUtils.delimitedListToStringArray(functionDefinition.replaceAll(",", "|").trim(), "|");
				for (String functionName : functionNames) {
					if (functionRegistrationNames.contains(functionName)) {
						if (logger.isDebugEnabled()) {
							logger.debug("Skipping function '" + functionName + "' since it is already present");
						}
					}
					else {
						Object functionCandidate = this.discoverFunctionInBeanFactory(functionName);
						if (functionCandidate != null) {
							Type functionType = null;
							FunctionRegistration functionRegistration = null;
							if (functionCandidate instanceof FunctionRegistration registration) {
								functionRegistration = registration;
							}
							else if (functionCandidate instanceof BiFunction || functionCandidate instanceof BiConsumer) {
								functionRegistration = this.registerMessagingBiFunction(functionCandidate, functionName);
							}
							else if (KotlinUtils.isKotlinType(functionCandidate)) {
								KotlinLambdaToFunctionAutoConfiguration.KotlinFunctionWrapper wrapper =
									new KotlinLambdaToFunctionAutoConfiguration.KotlinFunctionWrapper(functionCandidate);
								wrapper.setName(functionName);
								wrapper.setBeanFactory(this.applicationContext.getBeanFactory());
								functionRegistration = wrapper.getFunctionRegistration();
							}
							else if (this.isFunctionPojo(functionCandidate, functionName)
									&& FunctionTypeUtils.discoverFunctionalMethod(functionCandidate.getClass()) == null) {
								this.logNotAFunction(functionName, functionCandidate);
								continue;
							}
							else if (this.isFunctionPojo(functionCandidate, functionName)) {
								Method functionalMethod = FunctionTypeUtils.discoverFunctionalMethod(functionCandidate.getClass());
								functionCandidate = this.proxyTarget(functionCandidate, functionalMethod);
								functionType = FunctionTypeUtils.fromFunctionMethod(functionalMethod);
								// GH-1307: Mark this as a POJO function for special handling
								functionRegistration = new FunctionRegistration(functionCandidate, functionName)
										.type(functionType)
										.properties(Collections.singletonMap("isPojoFunction", "true"));
							}
							else if (this.isSpecialFunctionRegistration(functionName)) {
								functionRegistration = this.applicationContext
										.getBean(functionName + FunctionRegistration.REGISTRATION_NAME_SUFFIX, FunctionRegistration.class);
							}
							else {
								functionType = FunctionTypeUtils.discoverFunctionType(functionCandidate, functionName, this.applicationContext);
							}

							if (logger.isDebugEnabled()) {
								logger.debug("Discovered function type for: " + functionDefinition + " - " + functionType);
							}
							if (functionRegistration == null) {
								functionRegistration = new FunctionRegistration(functionCandidate, functionName).type(functionType);
							}
							this.applyDescription(functionRegistration, functionName);
							// Certain Kafka Streams functions such as KStream[] return types could be null (esp when using Kotlin).
							this.register(functionRegistration);
						}
						else {
							if (logger.isDebugEnabled()) {
								logger.debug("Function '" + functionName + "' is not available in FunctionCatalog or BeanFactory");
							}
						}
					}
				}
				function = super.doLookup(type, functionDefinition, expectedOutputMimeTypes);
			}
		}

		return (T) function;
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	private FunctionRegistration registerMessagingBiFunction(Object userFunction, String functionName) {
		Type biFunctionType = FunctionContextUtils.findType(this.applicationContext.getBeanFactory(), functionName);
		Type inputType1 = Object.class;
		Type inputType2 = Object.class;
		Type outputType = null;
		if (biFunctionType instanceof ParameterizedType parameterizedType) {
			Type[] typeArguments = parameterizedType.getActualTypeArguments();
			inputType1 = typeArguments[0];
			inputType2 = typeArguments[1];
			if (userFunction instanceof BiFunction && typeArguments.length > 2) {
				outputType = typeArguments[2];
			}
		}

		if (!FunctionTypeUtils.isTypeMap(inputType2)) {
			logger.debug("BiFunction's second argument must be assignable to Map, since BiFunction "
					+ "represents parsed Message with first argument being payload and second headers. "
					+ "Other signatures are not supported at the moment.");
		}

		ResolvableType messageType = ResolvableType.forClassWithGenerics(Message.class, ResolvableType.forType(inputType1));
		// For BiFunction the wrapper's output is the BiFunction's output. BiConsumer has no output;
		// its wrapper is intentionally typed as a Function (see FunctionRegistration#setUserFunction).
		Type biFunctionWrapperType = ResolvableType.forClassWithGenerics(Function.class, messageType,
				ResolvableType.forType(outputType != null ? outputType : inputType2)).getType();

		Function wrapperFunction = message -> {
			Object payload = ((Message) message).getPayload();
			if (MessageUtils.isKafkaNull(payload)) {
				payload = null;
			}
			if (userFunction instanceof BiConsumer biConsumer) {
				biConsumer.accept(payload, ((Message) message).getHeaders());
				return null;
			}
			else {
				return ((BiFunction) userFunction).apply(payload, ((Message) message).getHeaders());
			}
		};

		FunctionRegistration<Function> functionRegistration = new FunctionRegistration<>(wrapperFunction, functionName).type(biFunctionWrapperType);
		functionRegistration.setUserFunction(userFunction);
		return functionRegistration;
	}

	/*
	 * Copies the value of Spring's @Description (declared on the @Bean method or on the bean
	 * class) into the registration, unless a description was already provided.
	 */
	@SuppressWarnings("rawtypes")
	private void applyDescription(FunctionRegistration functionRegistration, String functionName) {
		if (functionRegistration.getDescription() != null || !this.applicationContext.containsBean(functionName)) {
			return;
		}
		try {
			Description description = this.applicationContext.getBeanFactory()
					.findAnnotationOnBean(functionName, Description.class);
			if (description != null && StringUtils.hasText(description.value())) {
				functionRegistration.description(description.value());
			}
		}
		catch (NoSuchBeanDefinitionException ex) {
			// bean is defined in a parent context; no description available
		}
	}

	private Object discoverFunctionInBeanFactory(String functionName) {
		Object functionCandidate = null;
		if (this.applicationContext.containsBean(functionName)) {
			functionCandidate = this.applicationContext.getBean(functionName);
		}
		else {
			try {
				functionCandidate = BeanFactoryAnnotationUtils.qualifiedBeanOfType(this.applicationContext.getBeanFactory(), Object.class, functionName);
			}
			catch (NoUniqueBeanDefinitionException e) {
				// ambiguous qualifier is a configuration error, so don't hide it
				throw e;
			}
			catch (NoSuchBeanDefinitionException e) {
				// ignore since there is no safe isAvailable-kind of method
			}
		}
		return functionCandidate;
	}

	@Override
	protected boolean containsFunction(String functionName) {
		return super.containsFunction(functionName) || this.applicationContext.containsBean(functionName);
	}

	private void logNotAFunction(String functionName, Object candidate) {
		if (logger.isDebugEnabled()) {
			logger.debug("Bean '" + functionName + "' of type " + candidate.getClass().getName()
					+ " has no functional method and will not be registered as a function");
		}
	}

	private boolean isFunctionPojo(Object functionCandidate, String functionName) {
		return !functionCandidate.getClass().isSynthetic()
			&& !(functionCandidate instanceof Supplier)
			&& !(functionCandidate instanceof Function)
			&& !(functionCandidate instanceof Consumer)
			&& !this.applicationContext.containsBean(functionName + FunctionRegistration.REGISTRATION_NAME_SUFFIX);
	}

	/**
	 * At the moment 'special function registration' simply implies that a bean under the provided functionName
	 * may have already been wrapped and registered as FunuctionRegistration with BeanFactory under the name of
	 * the function suffixed with {@link FunctionRegistration#REGISTRATION_NAME_SUFFIX}
	 * (e.g., 'myKotlinFunction_registration').
	 * <br><br>
	 * At the moment only Kotlin module does this
	 *
	 * @param functionName the name of the function
	 * @return true if this function candidate qualifies
	 */
	private boolean isSpecialFunctionRegistration(String functionName) {
		return this.applicationContext.containsBean(functionName + FunctionRegistration.REGISTRATION_NAME_SUFFIX);
	}

	private Object proxyTarget(Object targetFunction, Method actualMethodToCall) {
		ProxyFactory pf = new ProxyFactory(targetFunction);
		pf.setProxyTargetClass(true);
		pf.setInterfaces(Function.class);
		pf.addAdvice((MethodInterceptor) invocation -> {
			try {
				return actualMethodToCall.invoke(invocation.getThis(), invocation.getArguments());
			}
			catch (InvocationTargetException ex) {
				throw ex.getTargetException();
			}
		});
		return pf.getProxy();
	}
}
