package com.unisage.backend.logging;

import java.io.IOException;

import org.slf4j.MDC;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Resolves the request ID ({@link RequestIds}), puts it in the MDC for every log line of the
 * request, and echoes it in the {@code X-Request-ID} response header. Registered first in the
 * servlet chain by {@code config.RequestIdConfig}, also on ERROR/ASYNC dispatches: those reuse the
 * ID stored on the request instead of minting a second one.
 */
public class RequestIdFilter implements Filter {

    static final String ATTRIBUTE = RequestIdFilter.class.getName() + ".requestId";

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) servletRequest;
        HttpServletResponse response = (HttpServletResponse) servletResponse;

        String requestId = request.getAttribute(ATTRIBUTE) instanceof String existing
                ? existing
                : RequestIds.resolve(request.getHeader(RequestIds.HEADER));
        request.setAttribute(ATTRIBUTE, requestId);
        if (!response.isCommitted()) {
            response.setHeader(RequestIds.HEADER, requestId);
        }

        // Restore rather than blindly remove: an ERROR dispatch can run nested inside the REQUEST one.
        String previous = MDC.get(RequestIds.MDC_KEY);
        MDC.put(RequestIds.MDC_KEY, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            if (previous == null) {
                MDC.remove(RequestIds.MDC_KEY);
            } else {
                MDC.put(RequestIds.MDC_KEY, previous);
            }
        }
    }
}
