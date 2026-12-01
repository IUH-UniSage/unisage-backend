package com.unisage.backend.config;

import java.util.EnumSet;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import com.unisage.backend.logging.RequestIdFilter;

import jakarta.servlet.DispatcherType;

/**
 * Registers {@link RequestIdFilter} ahead of every other filter (Spring Security included) so
 * even a request rejected by the security chain logs and answers with its request ID.
 */
@Configuration
public class RequestIdConfig {

    @Bean
    public FilterRegistrationBean<RequestIdFilter> requestIdFilterRegistration() {
        FilterRegistrationBean<RequestIdFilter> registration = new FilterRegistrationBean<>(new RequestIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setDispatcherTypes(EnumSet.of(DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR));
        registration.addUrlPatterns("/*");
        return registration;
    }
}
