package com.unisage.backend.service.conversation;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;

import com.unisage.backend.dto.response.AdminConversationDetailResponse;
import com.unisage.backend.dto.response.AdminConversationResponse;
import com.unisage.backend.dto.response.AdminMessageHitResponse;
import com.unisage.backend.dto.response.PageResponse;
import com.unisage.backend.entity.enums.MsgRole;

public interface AdminConversationService {

    PageResponse<List<AdminConversationResponse>> search(AdminConversationFilter filter, Pageable pageable);

    /** {@code query} is message text, or an exact message or trace id. Blank finds nothing. */
    PageResponse<List<AdminMessageHitResponse>> searchMessages(
            String query, UUID conversationId, MsgRole role, Pageable pageable);

    AdminConversationDetailResponse getById(UUID id);

    /** Same soft delete as the owner's own, share links revoked with it. A repeat is a no-op. */
    void softDelete(UUID id);
}
