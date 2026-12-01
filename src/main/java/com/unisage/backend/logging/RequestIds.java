package com.unisage.backend.logging;

import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.MDC;

/**
 * One request ID that follows a request gateway -> backend -> agent and is printed on every log
 * line ({@code logging.pattern.correlation}), so a user reporting an error can hand over a single
 * reference and all three services' logs can be grepped for it. The header name, the accepted
 * format and the MDC key are a contract shared with unisage-gateway and unisage-agent.
 */
public final class RequestIds {

    public static final String HEADER = "X-Request-ID";
    public static final String MDC_KEY = "requestId";

    /** Anything else (too short/long, spaces, CR/LF, ...) is replaced: the value ends up in logs. */
    private static final Pattern VALID = Pattern.compile("^[A-Za-z0-9._-]{8,64}$");

    private RequestIds() {
    }

    public static boolean isValid(String value) {
        return value != null && VALID.matcher(value).matches();
    }

    /** The incoming value when it is safe to log as-is, otherwise a fresh UUID v4. */
    public static String resolve(String incoming) {
        return isValid(incoming) ? incoming : generate();
    }

    public static String generate() {
        return UUID.randomUUID().toString();
    }

    /** The ID of the request this thread is serving, or {@code null} (scheduled jobs, startup). */
    public static String current() {
        return MDC.get(MDC_KEY);
    }
}
