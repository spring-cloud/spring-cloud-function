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

package org.springframework.cloud.function.web.function;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.Collections;
import java.util.Set;
import java.util.function.Function;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.webflux.autoconfigure.error.DefaultErrorWebExceptionHandler;
import org.springframework.cloud.function.context.FunctionCatalog;
import org.springframework.cloud.function.context.FunctionProperties;
import org.springframework.cloud.function.context.FunctionalSpringApplication;
import org.springframework.cloud.function.context.catalog.FunctionTypeUtils;
import org.springframework.cloud.function.context.catalog.SimpleFunctionRegistry.FunctionInvocationWrapper;
import org.springframework.cloud.function.context.config.ContextFunctionCatalogInitializer;
import org.springframework.cloud.function.web.FunctionHttpProperties;
import org.springframework.cloud.function.web.constants.WebRequestConstants;
import org.springframework.cloud.function.web.util.FunctionWebRequestProcessingHelper;
import org.springframework.cloud.function.web.util.FunctionWrapper;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ApplicationContextEvent;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.SmartApplicationListener;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.reactive.HttpHandler;
import org.springframework.http.server.reactive.ReactorHttpHandlerAdapter;
import org.springframework.util.Assert;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.server.HandlerStrategies;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import org.springframework.web.reactive.function.server.ServerResponse.BodyBuilder;
import org.springframework.web.reactive.handler.WebFluxResponseStatusExceptionHandler;
import org.springframework.web.server.WebExceptionHandler;
import org.springframework.web.server.adapter.HttpWebHandlerAdapter;
import org.springframework.web.server.adapter.WebHttpHandlerBuilder;

import static org.springframework.web.reactive.function.server.RequestPredicates.GET;
import static org.springframework.web.reactive.function.server.RequestPredicates.POST;
import static org.springframework.web.reactive.function.server.RouterFunctions.route;
import static org.springframework.web.reactive.function.server.ServerResponse.status;

/**
 * @author Dave Syer
 * @author Oleg Zhurakousky
 * @author Chris Bono
 * @since 2.0
 */
public class FunctionEndpointInitializer implements ApplicationContextInitializer<GenericApplicationContext> {

	private static final boolean WEBFLUX = ClassUtils
			.isPresent("org.springframework.web.reactive.function.server.RouterFunction", null);

	private static final boolean ERROR_ATTRIBUTES = ClassUtils
		.isPresent("org.springframework.boot.webflux.error.ErrorAttributes", null);

	@Override
	public void initialize(GenericApplicationContext context) {
		if (WEBFLUX && ContextFunctionCatalogInitializer.enabled
				&& context.getEnvironment().getProperty(FunctionalSpringApplication.SPRING_WEB_APPLICATION_TYPE,
						WebApplicationType.class, WebApplicationType.REACTIVE) == WebApplicationType.REACTIVE
				&& context.getEnvironment().getProperty("spring.functional.enabled", Boolean.class, false)) {
			registerEndpoint(context);
			registerWebFluxAutoConfiguration(context);
		}
	}

	private void registerWebFluxAutoConfiguration(GenericApplicationContext context) {
		if (ERROR_ATTRIBUTES) {
			context.registerBean(DefaultErrorWebExceptionHandler.class, () -> ErrorHandlerRegistrar.errorHandler(context));
		}
		context.registerBean(WebHttpHandlerBuilder.WEB_HANDLER_BEAN_NAME, HttpWebHandlerAdapter.class,
				() -> httpHandler(context));
		context.addApplicationListener(new ServerListener(context));
	}

	private void registerEndpoint(GenericApplicationContext context) {
		context.registerBean(FunctionHttpProperties.class, () -> new FunctionHttpProperties());
		context.registerBean(FunctionEndpointFactory.class,
				() -> new FunctionEndpointFactory(context.getBean(FunctionProperties.class), context.getBean(FunctionCatalog.class),
						context.getEnvironment(), context.getBean(FunctionHttpProperties.class)));
		RouterFunctionRegister.register(context);
	}

	private HttpWebHandlerAdapter httpHandler(GenericApplicationContext context) {
		WebExceptionHandler exceptionHandler = context.getBeanProvider(WebExceptionHandler.class).stream().findFirst()
				.orElseGet(WebFluxResponseStatusExceptionHandler::new);
		return (HttpWebHandlerAdapter) RouterFunctions.toHttpHandler(context.getBean(RouterFunction.class),
				HandlerStrategies.empty().exceptionHandler(exceptionHandler)
						.codecs(config -> config.registerDefaults(true)).build());
	}



	private static final class RouterFunctionRegister {

		private static void register(GenericApplicationContext context) {
			context.registerBean(RouterFunction.class,
					() -> context.getBean(FunctionEndpointFactory.class).functionEndpoints());
		}

	}

	private static class ServerListener implements SmartApplicationListener {

		private static final Log logger = LogFactory.getLog(ServerListener.class);

		private final GenericApplicationContext context;

		private volatile DisposableServer server;

		private volatile boolean closed;

		ServerListener(GenericApplicationContext context) {
			this.context = context;
		}

		@Override
		public void onApplicationEvent(ApplicationEvent event) {
			ApplicationContext context = ((ApplicationContextEvent) event).getApplicationContext();
			if (context != this.context) {
				return;
			}
			if (event instanceof ContextClosedEvent) {
				this.closed = true;
				stopServer();
				return;
			}
			if (!ClassUtils.isPresent("org.springframework.http.server.reactive.HttpHandler", null)) {
				logger.info("No web server classes found so no server to start");
				return;
			}
			Integer port = Integer.valueOf(context.getEnvironment().resolvePlaceholders("${server.port:${PORT:8080}}"));
			String address = context.getEnvironment().resolvePlaceholders("${server.address:0.0.0.0}");
			if (port >= 0) {
				HttpHandler handler = context.getBeanProvider(HttpHandler.class).stream().findFirst().orElse(null);
				if (handler == null) {
					logger.info("No HttpHandler found so no server to start");
					return;
				}
				ReactorHttpHandlerAdapter adapter = new ReactorHttpHandlerAdapter(handler);
				HttpServer httpServer = HttpServer.create().host(address).port(port).handle(adapter);
				Thread thread = new Thread(
						() -> httpServer.bindUntilJavaShutdown(Duration.ofSeconds(60), (server) -> callback(server, context)),
						"server-startup");
				// keeps the JVM alive until the server is stopped
				thread.setDaemon(false);
				thread.start();
			}
		}

		private void stopServer() {
			DisposableServer server = this.server;
			if (server != null) {
				server.dispose();
			}
		}

		private void callback(DisposableServer server, ApplicationContext context) {
			this.server = server;
			if (this.closed) {
				// closed while the server was starting
				stopServer();
				return;
			}
			logger.info("HTTP server started on port: " + server.port());
			if (context instanceof ConfigurableApplicationContext) {
				((ConfigurableApplicationContext) context).getEnvironment().getPropertySources().addFirst(
					new MapPropertySource("functionalServerProps", Collections.singletonMap("local.server.port", server.port())));
			}
			try {
				double uptime = ManagementFactory.getRuntimeMXBean().getUptime();
				logger.info("JVM running for " + uptime + "ms");
			}
			catch (Throwable e) {
				// ignore
			}
		}

		@Override
		public boolean supportsEventType(Class<? extends ApplicationEvent> eventType) {
			return ContextRefreshedEvent.class.isAssignableFrom(eventType)
					|| ContextClosedEvent.class.isAssignableFrom(eventType);
		}

	}

}

class FunctionEndpointFactory {

	private static final Log logger = LogFactory.getLog(FunctionEndpointFactory.class);

	private final FunctionCatalog functionCatalog;

	private final String handler;

	private final FunctionProperties functionProperties;

	private final FunctionHttpProperties functionHttpProperties;

	private final String prefix;

	FunctionEndpointFactory(FunctionProperties functionProperties, FunctionCatalog functionCatalog, Environment environment, FunctionHttpProperties functionHttpProperties) {
		String handler = environment.resolvePlaceholders("${function.handler}");
		if (handler.startsWith("$")) {
			handler = null;
		}
		this.functionCatalog = functionCatalog;
		this.handler = handler;
		this.functionProperties = functionProperties;
		this.functionHttpProperties = functionHttpProperties;
		String prefix = environment.getProperty("spring.cloud.function.web.path", "");
		while (prefix.endsWith("/")) {
			prefix = prefix.substring(0, prefix.length() - 1);
		}
		this.prefix = prefix;
	}

	private FunctionInvocationWrapper extract(ServerRequest request) {
		FunctionInvocationWrapper function;
		String path = request.path();
		if (StringUtils.hasText(this.prefix)) {
			if (!FunctionWebRequestProcessingHelper.isUnderPrefix(path, this.prefix)) {
				return null;
			}
			path = path.substring(this.prefix.length());
		}
		if (handler != null) {
			logger.info("Configured function: " + handler);
			Set<String> names = this.functionCatalog.getNames(Function.class);
			Assert.isTrue(names.contains(handler), "Cannot locate function: " + handler);
			function = this.functionCatalog.lookup(Function.class, handler);
		}
		else {
			function = FunctionWebRequestProcessingHelper.findFunction(this.functionProperties, request.method(), functionCatalog, request.attributes(),
					path);
		}
		if (function != null) {
			FunctionWebRequestProcessingHelper.assertFunctionValidForMethod(request.method().name(), new FunctionWrapper(function, null),
					this.functionHttpProperties);
		}
		return function;
	}

	@SuppressWarnings({ "unchecked" })
	public <T> RouterFunction<?> functionEndpoints() {
		return route(POST("/**"), request -> {
			FunctionInvocationWrapper funcWrapper = extract(request);
			Class<?> outputType = funcWrapper == null ? Object.class
					: FunctionTypeUtils.getRawType(FunctionTypeUtils.getGenericType(funcWrapper.getOutputType()));
			FunctionWrapper wrapper = new FunctionWrapper(funcWrapper, null);
			Mono<ResponseEntity<?>> stream = request.bodyToMono(String.class)
					.flatMap(content -> (Mono<ResponseEntity<?>>) FunctionWebRequestProcessingHelper.processRequest(wrapper, content, false,
							functionHttpProperties.getIgnoredHeaders(), functionHttpProperties.getRequestOnlyHeaders()));

			return stream.flatMap(entity -> {
				BodyBuilder builder = status(entity.getStatusCode()).headers(headers -> headers.addAll(entity.getHeaders()));
				if (outputType == null) { // consumer
					return builder.build();
				}
				else {
					return builder.body(entity != null && entity.hasBody() ? Mono.just((T) entity.getBody()) : Mono.empty(), outputType);
				}
			});
		}).andRoute(GET("/**"), request -> {
			FunctionInvocationWrapper funcWrapper = extract(request);
			if (funcWrapper == null) {
				return ServerResponse.notFound().build();
			}
			Class<?> outputType = FunctionTypeUtils
					.getRawType(FunctionTypeUtils.getGenericType(funcWrapper.getOutputType()));
			if (funcWrapper.isSupplier()) {
				Object result = FunctionWebRequestProcessingHelper.invokeFunction(funcWrapper, null, funcWrapper.isInputTypeMessage());
				if (!(result instanceof Publisher)) {
					result = Mono.just(result);
				}
				return ServerResponse.ok().body(result, outputType);
			}
			else {
				FunctionWrapper wrapper = new FunctionWrapper(funcWrapper, null);

				wrapper.setHeaders(request.headers().asHttpHeaders());
				String argument = (String) request.attribute(WebRequestConstants.ARGUMENT).get();
				wrapper.setArgument(Flux.just(argument));
				Object result = FunctionWebRequestProcessingHelper.invokeFunction(funcWrapper, wrapper.getArgument(),
						funcWrapper.isInputTypeMessage());
				return ServerResponse.ok().body(result, outputType);
			}
		});
	}

}
