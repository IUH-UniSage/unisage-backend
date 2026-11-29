package com.unisage.backend.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.unisage.backend.entity.Document;
import com.unisage.backend.entity.enums.DocStatus;

@Repository
public interface DocumentRepository extends JpaRepository<Document, UUID>, JpaSpecificationExecutor<Document> {

    /** Admin list page: also fetches every relation a DocumentResponse row reads. */
    @Override
    @EntityGraph(attributePaths = {"createdBy", "updatedBy", "category", "docPackage", "minAccessLevel", "ingestedBy"})
    Page<Document> findAll(Specification<Document> spec, Pageable pageable);

    /** Statuses a guest may browse. OUTDATED was published and stays readable until re-ingested. */
    List<DocStatus> PUBLIC_LIBRARY_STATUSES = List.of(DocStatus.COMPLETED, DocStatus.OUTDATED);

    /** Public knowledge library: what a guest may browse. */
    @Query("""
        SELECT d FROM Document d
        LEFT JOIN FETCH d.category
        LEFT JOIN FETCH d.docPackage
        WHERE d.deletedAt IS NULL
          AND d.isPublic = true
          AND (d.isActive IS NULL OR d.isActive = true)
          AND d.status IN :statuses
        ORDER BY d.updatedAt DESC NULLS LAST, d.title
        """)
    List<Document> findPublicLibrary(@Param("statuses") List<DocStatus> statuses);

    List<Document> findByDocPackageIdAndDeletedAtIsNull(UUID docPackageId);

    List<Document> findByStatusAndDeletedAtIsNull(DocStatus status);

    /** UNISAGE-72: dashboard's "published documents" tile - COMPLETED is the closest analog to "published". */
    long countByStatusAndDeletedAtIsNull(DocStatus status);

    @Query("""
        SELECT COUNT(DISTINCT d.docPackage.id) FROM Document d
        WHERE d.status = :status AND d.deletedAt IS NULL
        """)
    long countDistinctDepartmentsByStatus(@Param("status") DocStatus status);
}
