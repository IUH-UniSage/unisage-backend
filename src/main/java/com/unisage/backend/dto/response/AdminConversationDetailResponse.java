package com.unisage.backend.dto.response;

import java.util.List;

/** An admin's read-only view of a conversation, messages oldest first. */
public record AdminConversationDetailResponse(
    AdminConversationResponse conversation,
    List<MessageResponse> messages
) {}
