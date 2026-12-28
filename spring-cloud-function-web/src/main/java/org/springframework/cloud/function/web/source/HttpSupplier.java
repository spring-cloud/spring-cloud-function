/*
 * Copyright 2018-present the original author or authors.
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

package org.springframework.cloud.function.web.source;

import java.time.Duration;
import java.util.function.Supplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import org.springframework.cloud.function.web.FunctionHttpProperties;
import org.springframework.cloud.function.web.util.HeaderUtils;
import org.springframework.http.HttpStatusCode;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * A {@link Supplier} that pulls data from an HTTP endpoint. Repeatedly polls the endpoint
 * and emits the body of each 2xx response. When a non-2xx response or a response without
 * a body (for example 204) is received, nothing is emitted and the next poll is delayed
 * by 1 sec.
 *
 * @author Dave Syer
 * @author Oleg Zhurakousky
 */
public class HttpSupplier implements Supplier<Flux<?>> {

	private static final Log logger = LogFactory.getLog(HttpSupplier.class);

	private static final Duration POLL_DELAY = Duration.ofSeconds(1);

	private final WebClient client;

	private final ExporterProperties props;

	private final FunctionHttpProperties httpProperties;

	/**
	 * @param client the WebClient to use. The baseUrl should be set.
	 * @param props the ExporterProperties to use to parameterize the requests.
	 */
	public HttpSupplier(WebClient client, ExporterProperties props, FunctionHttpProperties httpProperties) {
		this.client = client;
		this.props = props;
		this.httpProperties = httpProperties;
	}

	@Override
	public Flux<?> get() {
		return get(this.client);
	}

	private Flux<?> get(WebClient client) {
		Flux<?> result = client.get().uri(this.props.getSource().getUrl()).exchangeToMono(this::transform).repeat();
		if (this.props.isDebug()) {
			result = result.log();
		}
		return result.onErrorResume(TerminateException.class, error -> Mono.empty());
	}

	private Mono<?> transform(ClientResponse response) {
		HttpStatusCode status = response.statusCode();
		if (!status.is2xxSuccessful()) {
			if (this.props.isDebug()) {
				logger.info("Delaying supplier based on status=" + response.statusCode());
			}
			return delay();
		}
		return response.bodyToMono(this.props.getSource().getType())
				.map(value -> message(response, value))
				.switchIfEmpty(delay());
	}

	private static Mono<Object> delay() {
		return Mono.delay(POLL_DELAY).then(Mono.empty());
	}

	private Object message(ClientResponse response, Object payload) {
		if (!this.props.getSource().isIncludeHeaders()) {
			return payload;
		}
		return MessageBuilder.withPayload(payload)
				.copyHeaders(HeaderUtils.fromHttp(
						HeaderUtils.sanitize(response.headers().asHttpHeaders(), this.httpProperties.getIgnoredHeaders(), this.httpProperties.getRequestOnlyHeaders())))
				.setHeader("scf-sink-url", this.props.getSink().getUrl())
				.setHeader("scf-func-name", this.props.getSink().getName())
				.build();
	}

	@SuppressWarnings("serial")
	private static class TerminateException extends RuntimeException {

		@SuppressWarnings("unused")
		TerminateException() {
			super("Planned termination");
		}

		@Override
		public synchronized Throwable fillInStackTrace() {
			return this;
		}

	}
}
