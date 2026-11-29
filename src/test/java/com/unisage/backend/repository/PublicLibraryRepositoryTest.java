package com.unisage.backend.repository;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.unisage.backend.dto.response.PublicCategoryResponse;
import com.unisage.backend.entity.Category;
import com.unisage.backend.entity.Document;
import com.unisage.backend.entity.enums.DocStatus;

import static org.assertj.core.api.Assertions.assertThat;

/** The public library is open to guests: only public, live, published documents may be listed. */
@Testcontainers
@SpringBootTest
class PublicLibraryRepositoryTest {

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

    private Category category;

    private void save(String title, boolean isPublic, DocStatus status, LocalDateTime deletedAt) {
        documentRepository.save(Document.builder()
                .category(category)
                .title(title)
                .sourceUrl("key/" + title)
                .fileType("PDF")
                .isPublic(isPublic)
                .status(status)
                .deletedAt(deletedAt)
                .build());
    }

    @Test
    @Transactional
    void listsOnlyPublicLivePublishedDocuments() {
        category = categoryRepository.save(Category.builder()
                .name("Library test category")
                .description("test")
                .isActive(true)
                .build());
        save("published", true, DocStatus.COMPLETED, null);
        save("outdated", true, DocStatus.OUTDATED, null);
        save("pending", true, DocStatus.PENDING, null);
        save("private", false, DocStatus.COMPLETED, null);
        save("deleted", true, DocStatus.COMPLETED, LocalDateTime.now());

        assertThat(documentRepository.findPublicLibrary(List.of(DocStatus.COMPLETED, DocStatus.OUTDATED)))
                .extracting(Document::getTitle)
                .containsExactlyInAnyOrder("published", "outdated");

        assertThat(categoryRepository.findPublicLibraryCategories(DocumentRepository.PUBLIC_LIBRARY_STATUSES))
                .filteredOn(c -> c.name().equals("Library test category"))
                .extracting(PublicCategoryResponse::documentCount)
                .containsExactly(2L);
    }
}
