package com.unisage.backend.logging;

import java.io.IOException;

import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * Forwards the current request ID on calls to our own services (unisage-agent, the gateway health
 * probe) so their log lines carry the same reference. Without a request (scheduled jobs) nothing
 * is sent and the callee generates its own. Not for third-party endpoints (LiteLLM, Slack).
 */
public class RequestIdPropagationInterceptor implements ClientHttpRequestInterceptor {

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        String requestId = RequestIds.current();
        if (RequestIds.isValid(requestId)) {
            request.getHeaders().set(RequestIds.HEADER, requestId);
        }
        return execution.execute(request, body);
    }
}
