package com.unisage.backend.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * The real context: the filter runs ahead of Spring Security (a request the security chain rejects
 * still answers with its ID) and the console pattern from application.properties prints the ID.
 */
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RequestIdIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    @DynamicPropertySource
    static void dbProps(DynamicPropertyRegistry registry) {
        registry.add("DB_HOST", POSTGRES::getHost);
        registry.add("DB_PORT", () -> POSTGRES.getMappedPort(5432));
        registry.add("DB_NAME", POSTGRES::getDatabaseName);
        registry.add("DB_USER", POSTGRES::getUsername);
        registry.add("DB_PASSWORD", POSTGRES::getPassword);
    }

    @LocalServerPort
    private int port;

    private final TestRestTemplate restTemplate = new TestRestTemplate();

    @Test
    void requestRejectedBySecurity_stillEchoesTheIncomingRequestId() {
        ResponseEntity<String> response = get("/users", "gw-1234567890abcdef");

        assertThat(response.getStatusCode().is4xxClientError()).isTrue();
        assertThat(response.getHeaders().getFirst(RequestIds.HEADER)).isEqualTo("gw-1234567890abcdef");
    }

    @Test
    void invalidIncomingRequestId_isReplacedWithAUuid() {
        ResponseEntity<String> response = get("/users", "bad id!");

        String echoed = response.getHeaders().getFirst(RequestIds.HEADER);
        assertThat(echoed).isNotEqualTo("bad id!");
        assertThat(UUID.fromString(echoed).version()).isEqualTo(4);
    }

    @Test
    void consolePattern_printsTheRequestIdOnEveryLine(CapturedOutput output) {
        MDC.put(RequestIds.MDC_KEY, "log-check-12345678");
        try {
            LoggerFactory.getLogger(RequestIdIntegrationTest.class).info("inside a request");
        } finally {
            MDC.remove(RequestIds.MDC_KEY);
        }
        LoggerFactory.getLogger(RequestIdIntegrationTest.class).info("outside a request");

        assertThat(output.getOut()).containsPattern("\\[log-check-12345678\\] \\S+ +: inside a request");
        assertThat(output.getOut()).containsPattern("\\[-\\] \\S+ +: outside a request");
    }

    private ResponseEntity<String> get(String path, String requestId) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(RequestIds.HEADER, requestId);
        return restTemplate.exchange("http://localhost:" + port + "/api/v1" + path,
                HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }
}
