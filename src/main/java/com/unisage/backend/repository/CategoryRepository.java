package com.unisage.backend.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.unisage.backend.dto.response.PublicCategoryResponse;
import com.unisage.backend.entity.Category;
import com.unisage.backend.entity.enums.DocStatus;

@Repository
public interface CategoryRepository extends JpaRepository<Category, UUID> {

    boolean existsByName(String name);

    /** Public library: categories counted over the same documents DocumentRepository.findPublicLibrary lists. */
    @Query("""
        SELECT new com.unisage.backend.dto.response.PublicCategoryResponse(c.name, c.description, COUNT(d))
        FROM Document d JOIN d.category c
        WHERE d.deletedAt IS NULL
          AND d.isPublic = true
          AND (d.isActive IS NULL OR d.isActive = true)
          AND d.status IN :statuses
          AND (c.isActive IS NULL OR c.isActive = true)
        GROUP BY c.name, c.description
        ORDER BY COUNT(d) DESC, c.name
        """)
    List<PublicCategoryResponse> findPublicLibraryCategories(@Param("statuses") List<DocStatus> statuses);

    @Override
    @EntityGraph(attributePaths = {"createdBy", "updatedBy"})
    List<Category> findAll();
}
