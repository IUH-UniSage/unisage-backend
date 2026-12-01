package com.unisage.backend.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void validIncomingHeader_isKept_inMdcAndResponse() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestIds.HEADER, "gw-Req_123.abc");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seenInChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> seenInChain.set(MDC.get(RequestIds.MDC_KEY)));

        assertThat(seenInChain.get()).isEqualTo("gw-Req_123.abc");
        assertThat(response.getHeader(RequestIds.HEADER)).isEqualTo("gw-Req_123.abc");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "short",                                    // < 8 chars
            "has space in it",
            "abc12345\nINFO forged log line",           // log injection attempt
            "abc12345;rm",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", // 65 chars
            ""
    })
    void invalidIncomingHeader_isReplacedWithUuid(String incoming) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestIds.HEADER, incoming);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seenInChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> seenInChain.set(MDC.get(RequestIds.MDC_KEY)));

        assertGeneratedUuid(seenInChain.get());
        assertThat(seenInChain.get()).isNotEqualTo(incoming);
        assertThat(response.getHeader(RequestIds.HEADER)).isEqualTo(seenInChain.get());
    }

    @Test
    void missingHeader_generatesUuid_andSetsResponseHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seenInChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> seenInChain.set(MDC.get(RequestIds.MDC_KEY)));

        assertGeneratedUuid(seenInChain.get());
        assertThat(response.getHeader(RequestIds.HEADER)).isEqualTo(seenInChain.get());
    }

    @Test
    void mdcIsClearedAfterRequest() throws Exception {
        filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), (req, res) -> { });

        assertThat(MDC.get(RequestIds.MDC_KEY)).isNull();
    }

    @Test
    void mdcIsClearedEvenWhenChainThrows() {
        FilterChain failing = (req, res) -> {
            throw new ServletException("boom");
        };

        assertThatThrownBy(() -> filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), failing))
                .isInstanceOf(ServletException.class);
        assertThat(MDC.get(RequestIds.MDC_KEY)).isNull();
    }

    @Test
    void errorDispatch_reusesTheSameIdAsTheOriginalRequest() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> first = new AtomicReference<>();
        AtomicReference<String> onError = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> first.set(MDC.get(RequestIds.MDC_KEY)));
        request.setDispatcherType(DispatcherType.ERROR);
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> onError.set(MDC.get(RequestIds.MDC_KEY)));

        assertThat(onError.get()).isNotNull().isEqualTo(first.get());
    }

    private static void assertGeneratedUuid(String value) {
        assertThat(value).isNotNull();
        assertThat(UUID.fromString(value).version()).isEqualTo(4);
        assertThat(RequestIds.isValid(value)).isTrue();
    }
}
