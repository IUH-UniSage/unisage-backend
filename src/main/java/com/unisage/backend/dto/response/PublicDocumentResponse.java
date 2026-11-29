package com.unisage.backend.dto.response;

import java.time.LocalDateTime;
import java.util.UUID;

import lombok.Builder;

/** One row of the public knowledge library. No storage key, file URL or admin fields. */
@Builder
public record PublicDocumentResponse(
    UUID id,
    String title,
    String fileType,
    String categoryName,
    String departmentName,
    LocalDateTime updatedAt
) {}
