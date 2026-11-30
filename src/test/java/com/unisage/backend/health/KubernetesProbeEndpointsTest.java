package com.unisage.backend.health;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.health.HealthEndpointGroup;
import org.springframework.boot.actuate.health.HealthEndpointGroups;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.unisage.backend.service.health.SystemHealthCheckService;

import io.minio.MinioClient;

/**
 * Kubelet probes on k3s: {@code /actuator/health/liveness} and {@code /actuator/health/readiness}
 * hit the pod directly (node IP, no JWT, no gateway). Runs with profile {@code prod} and an
 * {@code INTERNAL_ALLOWED_CIDRS} that does not cover the caller (loopback), so the /internal/**
 * CIDR filter is shown not to interfere. MinIO is mocked (no MinIO needed); the agent and gateway
 * are unreachable on purpose, so the root aggregate is DOWN while the probes stay UP.
 *
 * <p>Ordered: the last test stops Postgres and checks readiness turns 503 while liveness stays 200.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("prod")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class KubernetesProbeEndpointsTest {

    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("DB_HOST", POSTGRES::getHost);
        registry.add("DB_PORT", () -> POSTGRES.getMappedPort(5432));
        registry.add("DB_NAME", POSTGRES::getDatabaseName);
        registry.add("DB_USER", POSTGRES::getUsername);
        registry.add("DB_PASSWORD", POSTGRES::getPassword);
        // Valid prod /internal/** config so InternalSecretStartupCheck passes; pod CIDR only.
        registry.add("app.internal.secret-key", () -> "a-real-prod-secret-at-least-32-characters-long");
        registry.add("app.internal.allowed-cidrs", () -> "10.42.0.0/16");
        // Agent/gateway down: nothing listens on port 1.
        registry.add("app.health-check.gateway-url", () -> "http://127.0.0.1:1");
        registry.add("app.health-check.agent-url", () -> "http://127.0.0.1:1");
        registry.add("app.health-check.timeout-ms", () -> "500");
        registry.add("app.model-pricing.sync-on-startup", () -> "false");
        // Fail fast once the DB is stopped instead of waiting the 30 s production timeout.
        registry.add("spring.datasource.hikari.connection-timeout", () -> "1000");
        registry.add("spring.datasource.hikari.validation-timeout", () -> "500");
    }

    /** Replaces MinioConfig#minioClient, which would otherwise need a live MinIO at startup. */
    @MockitoBean(name = "minioClient")
    private MinioClient minioClient;

    @LocalServerPort
    private int port;

    @Autowired
    private HealthEndpointGroups healthEndpointGroups;

    @Autowired
    private SystemHealthCheckService systemHealthCheckService;

    private final TestRestTemplate restTemplate = new TestRestTemplate();

    private ResponseEntity<String> get(String path) {
        return restTemplate.getForEntity("http://localhost:" + port + "/api/v1" + path, String.class);
    }

    @Test
    @Order(1)
    void liveness_isPublicAndUp_evenWithAgentGatewayAndMinioDown() {
        ResponseEntity<String> response = get("/actuator/health/liveness");

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    @Order(2)
    void readiness_isPublicAndUp_whenDbIsUp() {
        ResponseEntity<String> response = get("/actuator/health/readiness");

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    @Order(3)
    void probeGroups_containOnlyTheIntendedIndicators() {
        HealthEndpointGroup liveness = healthEndpointGroups.get("liveness");
        HealthEndpointGroup readiness = healthEndpointGroups.get("readiness");

        assertThat(liveness).isNotNull();
        assertThat(liveness.isMember("livenessState")).isTrue();
        for (String other : new String[] {"db", "readinessState", "agent", "gateway", "minio", "redis"}) {
            assertThat(liveness.isMember(other)).as("liveness includes %s", other).isFalse();
        }

        assertThat(readiness).isNotNull();
        assertThat(readiness.isMember("readinessState")).isTrue();
        assertThat(readiness.isMember("db")).isTrue();
        for (String other : new String[] {"livenessState", "agent", "gateway", "minio", "redis"}) {
            assertThat(readiness.isMember(other)).as("readiness includes %s", other).isFalse();
        }
    }

    @Test
    @Order(4)
    void rootHealth_unchanged_stillAggregatesEverythingAndHidesComponents() {
        // Agent/gateway unreachable and the mocked MinIO bucket "missing" -> DOWN, as before.
        ResponseEntity<String> response = get("/actuator/health");

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).doesNotContain("components");
    }

    @Test
    @Order(5)
    void adminHealth_componentsMap_doesNotGainProbeStateEntries() {
        var components = systemHealthCheckService.checkNow().components();

        assertThat(components).containsKeys("db", "agent", "gateway", "minio");
        assertThat(components).doesNotContainKeys("livenessState", "readinessState");
    }

    @Test
    @Order(6)
    void dbDown_readinessIs503_livenessStays200() {
        POSTGRES.stop();

        ResponseEntity<String> readiness = get("/actuator/health/readiness");
        ResponseEntity<String> liveness = get("/actuator/health/liveness");

        assertThat(readiness.getStatusCode().value()).isEqualTo(503);
        assertThat(readiness.getBody()).contains("\"status\":\"DOWN\"");
        assertThat(liveness.getStatusCode().value()).isEqualTo(200);
        assertThat(liveness.getBody()).contains("\"status\":\"UP\"");
    }
}
