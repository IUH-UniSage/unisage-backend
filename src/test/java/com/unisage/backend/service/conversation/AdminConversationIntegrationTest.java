package com.unisage.backend.service.conversation;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.unisage.backend.entity.Conversation;
import com.unisage.backend.entity.Role;
import com.unisage.backend.entity.User;
import com.unisage.backend.repository.ConversationRepository;
import com.unisage.backend.repository.UserRepository;
import com.unisage.backend.security.JwtUtil;

import static org.assertj.core.api.Assertions.assertThat;

/** Admin "Quản lý hội thoại" against real Postgres and HTTP: V47 permissions, filters, delete. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AdminConversationIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("DB_HOST", POSTGRES::getHost);
        registry.add("DB_PORT", () -> POSTGRES.getMappedPort(5432));
        registry.add("DB_NAME", POSTGRES::getDatabaseName);
        registry.add("DB_USER", POSTGRES::getUsername);
        registry.add("DB_PASSWORD", POSTGRES::getPassword);
    }

    @LocalServerPort
    private int port;

    private final TestRestTemplate rest = new TestRestTemplate();
    private final ObjectMapper json = new ObjectMapper();

    @Autowired
    private JwtUtil jwtUtil;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ConversationRepository conversationRepository;

    @Test
    void onlyAdmins_searchOpenAndDeleteEveryonesConversations() throws Exception {
        UUID userId = idOf("US-001");
        String userJwt = jwt(userId, "US-001");
        String adminJwt = jwt(idOf("SA-001"), "SA-001");
        Conversation conversation = conversationRepository.save(Conversation.builder()
                .user(userRepository.getReferenceById(userId)).title("Đăng ký học phần").build());
        String path = "/admin/conversations/" + conversation.getId();

        // The end user holds CONVERSATION_ALL, which must not reach any of the admin routes.
        assertThat(status(HttpMethod.GET, "/admin/conversations", userJwt)).isEqualTo(403);
        assertThat(status(HttpMethod.GET, path, userJwt)).isEqualTo(403);
        assertThat(status(HttpMethod.DELETE, path, userJwt)).isEqualTo(403);

        // Title (accent-insensitive) and owner code both match.
        for (String term : List.of("dang ky", "US-001")) {
            JsonNode page = data(call(HttpMethod.GET,
                    "/admin/conversations?guest=false&deleted=false&page=1&search={t}".replace("{t}", term),
                    adminJwt, null));
            assertThat(page.get("totalItems").asLong()).as(term).isEqualTo(1);
            assertThat(page.get("data").get(0).get("ownerCode").asText()).isEqualTo("US-001");
        }
        assertThat(data(call(HttpMethod.GET, "/admin/conversations?guest=true", adminJwt, null))
                .get("totalItems").asLong()).isZero();

        JsonNode detail = data(call(HttpMethod.GET, path, adminJwt, null));
        assertThat(detail.get("conversation").get("title").asText()).isEqualTo("Đăng ký học phần");
        assertThat(detail.get("messages").size()).isZero();

        // One answer traced to a document that no longer exists, and one to a private document
        // the owner has no grant for.
        UUID answerId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        jdbc.update("INSERT INTO documents (id, created_at, is_active, department_id, title, source_url, "
                + "file_type, is_public, status, version) SELECT ?, now(), true, d.id, 'Quy chế nội bộ', 'k', "
                + "'pdf', false, 'COMPLETED', 1 FROM departments d LIMIT 1", documentId);
        jdbc.update("INSERT INTO messages (id, created_at, is_active, conversation_id, role, content, status) "
                + "VALUES (?, now(), true, ?, 'ASSISTANT', 'Trả lời', 'COMPLETED')", answerId, conversation.getId());
        jdbc.update("INSERT INTO message_traces (message_id, trace_id, chunks, web_sources, created_at) "
                + "VALUES (?, 't-1', CAST(? AS jsonb), '[]'::jsonb, now())", answerId,
                "[{\"documentId\":\"" + documentId + "\",\"content\":\"đoạn\"},{\"documentId\":\""
                        + missingId + "\"}]");
        jdbc.update("DELETE FROM user_department_access WHERE user_id = ?", userId);

        assertThat(status(HttpMethod.GET, path + "/trace", userJwt)).isEqualTo(403);
        JsonNode trace = data(call(HttpMethod.GET, path + "/trace", adminJwt, null));
        assertThat(trace.get("owner").get("roleName").asText()).isEqualTo("USER");
        assertThat(trace.get("answers").get(0).get("traceId").asText()).isEqualTo("t-1");
        assertThat(trace.get("answers").get(0).get("chunks").get(0).get("content").asText()).isEqualTo("đoạn");
        assertThat(trace.get("documents").get(0).get("allowed").asBoolean()).isFalse();
        assertThat(trace.get("documents").get(0).get("reason").asText()).isEqualTo("NO_DEPARTMENT_GRANT");
        assertThat(trace.get("documents").get(1).get("reason").asText()).isEqualTo("DOCUMENT_NOT_FOUND");

        // The list also finds a conversation by message text, message id or trace id.
        for (String term : List.of("tra loi", answerId.toString(), "t-1", conversation.getId().toString())) {
            assertThat(data(call(HttpMethod.GET, "/admin/conversations?search=" + term, adminJwt, null))
                    .get("totalItems").asLong()).as(term).isEqualTo(1);
        }
        assertThat(data(call(HttpMethod.GET, "/admin/conversations?hasError=true", adminJwt, null))
                .get("totalItems").asLong()).isZero();
        assertThat(data(call(HttpMethod.GET,
                "/admin/conversations?fromDate=2000-01-01T00:00:00&toDate=2000-01-02T00:00:00", adminJwt, null))
                .get("totalItems").asLong()).isZero();

        // Message search: same terms, optionally narrowed; the user role cannot call it.
        assertThat(status(HttpMethod.GET, "/admin/conversations/messages?q=t-1", userJwt)).isEqualTo(403);
        JsonNode hits = data(call(HttpMethod.GET,
                "/admin/conversations/messages?q=tra loi&role=ASSISTANT&conversationId=" + conversation.getId(),
                adminJwt, null));
        assertThat(hits.get("totalItems").asLong()).isEqualTo(1);
        assertThat(hits.get("data").get(0).get("snippet").asText()).isEqualTo("Trả lời");
        assertThat(hits.get("data").get(0).get("traceId").asText()).isEqualTo("t-1");
        assertThat(data(call(HttpMethod.GET, "/admin/conversations/messages?q=tra loi&role=USER", adminJwt, null))
                .get("totalItems").asLong()).isZero();

        // By the owner's grant: a parent department matches a grant under it, at that level only.
        UUID parentId = UUID.randomUUID();
        UUID childId = UUID.randomUUID();
        String insertDepartment = "INSERT INTO departments (id, created_at, is_active, name, parent_id) "
                + "VALUES (?, now(), true, ?, ?)";
        jdbc.update(insertDepartment, parentId, "KHOA_TEST", null);
        jdbc.update(insertDepartment, childId, "BM_TEST", parentId);
        jdbc.update("INSERT INTO user_department_access (user_id, department_id, access_level_id) "
                + "SELECT ?, ?, id FROM access_levels WHERE level = 2", userId, childId);
        String list = "/admin/conversations?";
        for (String match : List.of("departmentId=" + parentId, "departmentId=" + childId + "&accessLevel=2",
                "accessLevel=2", "role=USER")) {
            assertThat(data(call(HttpMethod.GET, list + match, adminJwt, null)).get("totalItems").asLong())
                    .as(match).isEqualTo(1);
        }
        for (String miss : List.of("departmentId=" + parentId + "&accessLevel=3", "role=SUPER_ADMIN")) {
            assertThat(data(call(HttpMethod.GET, list + miss, adminJwt, null)).get("totalItems").asLong())
                    .as(miss).isZero();
        }
        JsonNode row = data(call(HttpMethod.GET, list, adminJwt, null)).get("data").get(0);
        assertThat(row.get("ownerRole").asText()).isEqualTo("USER");
        assertThat(row.get("ownerDepartments").get(0).get("accessLevel").asInt()).isEqualTo(2);
        assertThat(row.get("errorCount").asLong()).isZero();

        // Where a conversation was started from, recorded on creation and searchable by IP.
        HttpHeaders browser = new HttpHeaders();
        browser.setContentType(MediaType.APPLICATION_JSON);
        browser.setBearerAuth(userJwt);
        browser.set("X-Forwarded-For", "203.0.113.7, 10.0.0.1");
        browser.set(HttpHeaders.USER_AGENT, "Mozilla/5.0 test");
        assertThat(rest.exchange("http://localhost:" + port + "/api/v1/conversations", HttpMethod.POST,
                new HttpEntity<>("{\"title\":\"Từ trình duyệt\"}", browser), String.class)
                .getStatusCode().value()).isEqualTo(201);
        JsonNode fromBrowser = data(call(HttpMethod.GET, list + "search=203.0.113.7", adminJwt, null));
        assertThat(fromBrowser.get("totalItems").asLong()).isEqualTo(1);
        assertThat(fromBrowser.get("data").get(0).get("userAgent").asText()).isEqualTo("Mozilla/5.0 test");
        assertThat(fromBrowser.get("data").get(0).get("ticketCount").asLong()).isZero();
        assertThat(data(call(HttpMethod.GET, list + "hasTicket=true", adminJwt, null))
                .get("totalItems").asLong()).isZero();
        assertThat(data(call(HttpMethod.GET, path + "/trace", adminJwt, null)).get("usages").size()).isZero();

        assertThat(status(HttpMethod.DELETE, path, adminJwt)).isEqualTo(200);
        assertThat(data(call(HttpMethod.GET, "/admin/conversations?deleted=true", adminJwt, null))
                .get("data").get(0).get("deletedAt").isNull()).isFalse();
        assertThat(data(call(HttpMethod.GET, "/conversations", userJwt, null)).size()).isEqualTo(1);
    }

    private UUID idOf(String code) {
        return jdbc.queryForObject("SELECT id FROM users WHERE code = ?", UUID.class, code);
    }

    private int status(HttpMethod method, String path, String jwt) {
        return call(method, path, jwt, null).getStatusCode().value();
    }

    private String jwt(UUID id, String code) {
        // Only the id is trusted downstream; DynamicAuthorizationManager reloads the real user.
        User principal = User.builder().id(id).code(code).role(Role.builder().name("ANY").build()).build();
        return jwtUtil.generateAccessToken(principal, List.of(), List.of());
    }

    private ResponseEntity<String> call(HttpMethod method, String path, String jwt, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (jwt != null) {
            headers.setBearerAuth(jwt);
        }
        return rest.exchange("http://localhost:" + port + "/api/v1" + path, method,
                new HttpEntity<>(body, headers), String.class);
    }

    private JsonNode data(ResponseEntity<String> response) throws Exception {
        assertThat(response.getStatusCode().is2xxSuccessful()).as(response.getBody()).isTrue();
        JsonNode root = json.readTree(response.getBody());
        assertThat(root.get("code").asInt()).isEqualTo(1000);
        return root.get("data");
    }
}
