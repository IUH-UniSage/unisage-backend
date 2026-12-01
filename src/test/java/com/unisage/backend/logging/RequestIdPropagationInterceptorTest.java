package com.unisage.backend.logging;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

class RequestIdPropagationInterceptorTest {

    private static final String URL = "http://agent.test/api/v1/health";

    private RestTemplate restTemplate;
    private MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        restTemplate = new RestTemplate();
        restTemplate.getInterceptors().add(new RequestIdPropagationInterceptor());
        server = MockRestServiceServer.bindTo(restTemplate).build();
    }

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void copiesCurrentRequestIdIntoOutgoingHeader() {
        MDC.put(RequestIds.MDC_KEY, "req-12345678");
        server.expect(requestTo(URL))
                .andExpect(header(RequestIds.HEADER, "req-12345678"))
                .andRespond(withSuccess());

        restTemplate.getForObject(URL, String.class);

        server.verify();
    }

    @Test
    void sendsNoHeaderOutsideARequest() {
        server.expect(requestTo(URL))
                .andExpect(headerDoesNotExist(RequestIds.HEADER))
                .andRespond(withSuccess());

        restTemplate.getForObject(URL, String.class);

        server.verify();
    }
}
