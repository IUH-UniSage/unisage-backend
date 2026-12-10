package com.unisage.backend.service.document;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.unisage.backend.entity.Category;
import com.unisage.backend.entity.Department;
import com.unisage.backend.entity.Document;
import com.unisage.backend.entity.enums.DocStatus;
import com.unisage.backend.repository.CategoryRepository;
import com.unisage.backend.repository.DepartmentRepository;
import com.unisage.backend.repository.DocumentRepository;

import static org.assertj.core.api.Assertions.assertThat;

/** The admin document list's filters run as SQL against Postgres (unaccent included). */
@Testcontainers
@SpringBootTest
@Transactional
class DocumentListFilterTest {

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

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private DepartmentRepository departmentRepository;

    private Category rules;
    private Category forms;
    private Department training;

    @BeforeEach
    void seed() {
        rules = categoryRepository.save(Category.builder()
                .name("Filter test rules").description("test").isActive(true).build());
        forms = categoryRepository.save(Category.builder()
                .name("Filter test forms").description("test").isActive(true).build());
        training = departmentRepository.save(Department.builder()
                .name("Filter test training").description("test").build());

        save("Quy chế đào tạo", rules, training, DocStatus.COMPLETED, null);
        save("Mẫu đơn xin nghỉ", forms, training, DocStatus.PENDING, null);
        save("Quy định học phí", rules, null, DocStatus.FAILED, null);
        save("Quy chế đã xóa", rules, training, DocStatus.COMPLETED, LocalDateTime.now());
        documentRepository.save(Document.builder()
                .category(forms)
                .title("Quy trình cấp lại thẻ")
                .sourceUrl(UUID.randomUUID() + "_QT-07_cap-lai-the-sinh-vien.pdf")
                .fileType("PDF")
                .isPublic(false)
                .status(DocStatus.COMPLETED)
                .build());
    }

    private void save(String title, Category category, Department department, DocStatus status,
                      LocalDateTime deletedAt) {
        documentRepository.save(Document.builder()
                .category(category)
                .docPackage(department)
                .title(title)
                .sourceUrl("key/" + title)
                .fileType("PDF")
                .isPublic(false)
                .status(status)
                .deletedAt(deletedAt)
                .build());
    }

    private List<String> titles(String q, DocStatus status, UUID categoryId, UUID departmentId) {
        return documentRepository.findAll(
                        DocumentServiceImpl.documentFilter(q, status, categoryId, departmentId),
                        PageRequest.of(0, 50))
                .map(Document::getTitle)
                .filter(title -> title.startsWith("Quy") || title.startsWith("Mẫu"))
                .toList();
    }

    @Test
    void noFilterListsEveryLiveDocument() {
        assertThat(titles(null, null, null, null)).containsExactlyInAnyOrder(
                "Quy chế đào tạo", "Mẫu đơn xin nghỉ", "Quy định học phí", "Quy trình cấp lại thẻ");
    }

    @Test
    void searchMatchesTitleWithoutAccentsOrCase() {
        assertThat(titles("  QUY CHE  ", null, null, null)).containsExactly("Quy chế đào tạo");
        assertThat(titles("dao tao", null, null, null)).containsExactly("Quy chế đào tạo");
    }

    @Test
    void searchMatchesTheUploadedFileName() {
        assertThat(titles("qt-07", null, null, null)).containsExactly("Quy trình cấp lại thẻ");
        assertThat(titles("CAP-LAI-THE", null, null, null)).containsExactly("Quy trình cấp lại thẻ");
        assertThat(titles(".pdf", null, null, null)).containsExactly("Quy trình cấp lại thẻ");
    }

    @Test
    void filtersCombineWithAnd() {
        assertThat(titles(null, null, rules.getId(), null))
                .containsExactlyInAnyOrder("Quy chế đào tạo", "Quy định học phí");
        assertThat(titles(null, null, null, training.getId()))
                .containsExactlyInAnyOrder("Quy chế đào tạo", "Mẫu đơn xin nghỉ");
        assertThat(titles(null, DocStatus.PENDING, null, training.getId()))
                .containsExactly("Mẫu đơn xin nghỉ");
        assertThat(titles("quy", DocStatus.COMPLETED, rules.getId(), training.getId()))
                .containsExactly("Quy chế đào tạo");
    }
}
