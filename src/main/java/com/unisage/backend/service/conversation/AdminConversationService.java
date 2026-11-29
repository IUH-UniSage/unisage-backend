package com.unisage.backend.service.conversation;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;

import com.unisage.backend.dto.response.AdminConversationDetailResponse;
import com.unisage.backend.dto.response.AdminConversationResponse;
import com.unisage.backend.dto.response.PageResponse;

public interface AdminConversationService {

    /** Null filters are ignored; {@code search} matches the title or the owner's name/code/email. */
    PageResponse<List<AdminConversationResponse>> search(
            String search, Boolean guest, Boolean deleted, Pageable pageable);

    AdminConversationDetailResponse getById(UUID id);

    /** Same soft delete as the owner's own, share links revoked with it. A repeat is a no-op. */
    void softDelete(UUID id);
}
