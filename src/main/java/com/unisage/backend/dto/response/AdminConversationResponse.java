package com.unisage.backend.dto.response;

import java.time.LocalDateTime;
import java.util.UUID;

import lombok.Builder;

/** One row of the admin conversation list. Owner fields are null for a guest conversation. */
@Builder
public record AdminConversationResponse(
    UUID id,
    String title,
    boolean guest,
    UUID ownerId,
    String ownerName,
    String ownerCode,
    String ownerEmail,
    long messageCount,
    LocalDateTime createdAt,
    LocalDateTime updatedAt,
    /** When it was deleted (by its owner, an admin or retention), null while live. */
    LocalDateTime deletedAt
) {}
