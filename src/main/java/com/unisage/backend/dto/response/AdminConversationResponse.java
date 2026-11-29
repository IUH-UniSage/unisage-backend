package com.unisage.backend.dto.response;

import java.time.LocalDateTime;
import java.util.List;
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
    String ownerRole,
    /** The owner's current department grants; empty for a guest. */
    List<AdminConversationTraceResponse.DepartmentGrant> ownerDepartments,
    /** Answers that ended in an error. */
    long errorCount,
    /** Support tickets filed on its messages. */
    long ticketCount,
    String clientIp,
    String userAgent,
    long messageCount,
    LocalDateTime createdAt,
    LocalDateTime updatedAt,
    /** When it was deleted (by its owner, an admin or retention), null while live. */
    LocalDateTime deletedAt
) {}
