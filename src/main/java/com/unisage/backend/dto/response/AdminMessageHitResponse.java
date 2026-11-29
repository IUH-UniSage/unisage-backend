package com.unisage.backend.dto.response;

import java.time.LocalDateTime;
import java.util.UUID;

import com.unisage.backend.entity.enums.MsgRole;
import com.unisage.backend.entity.enums.MsgStatus;

import lombok.Builder;

/** One message found by the admin message search, with enough context to open it. */
@Builder
public record AdminMessageHitResponse(
    UUID messageId,
    UUID conversationId,
    String conversationTitle,
    boolean guest,
    String ownerName,
    String ownerCode,
    MsgRole role,
    MsgStatus status,
    /** The text around the match, or the start of the message for an ID match. */
    String snippet,
    String traceId,
    LocalDateTime createdAt
) {}
