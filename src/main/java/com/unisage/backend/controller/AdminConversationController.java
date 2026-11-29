package com.unisage.backend.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.unisage.backend.dto.response.AdminConversationDetailResponse;
import com.unisage.backend.dto.response.AdminConversationResponse;
import com.unisage.backend.dto.response.AdminConversationTraceResponse;
import com.unisage.backend.dto.response.ApiResponse;
import com.unisage.backend.dto.response.PageResponse;
import com.unisage.backend.service.conversation.AdminConversationService;
import com.unisage.backend.service.conversation.AdminConversationTraceService;

import lombok.RequiredArgsConstructor;

/**
 * Everyone's conversations, for administrators (CONVERSATION_ADMIN_* permissions). Deliberately not
 * under {@code /conversations/**}: end users hold CONVERSATION_ALL on that path.
 */
@RestController
@RequestMapping("/admin/conversations")
@RequiredArgsConstructor
public class AdminConversationController {

    private final AdminConversationService adminConversationService;
    private final AdminConversationTraceService adminConversationTraceService;

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<List<AdminConversationResponse>>>> search(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) Boolean guest,
            @RequestParam(required = false) Boolean deleted,
            @PageableDefault(sort = "updatedAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(ApiResponse.success(
                adminConversationService.search(search, guest, deleted, pageable)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<AdminConversationDetailResponse>> getById(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(adminConversationService.getById(id)));
    }

    /** Chunks behind each answer, with the owner's and the documents' permissions. */
    @GetMapping("/{id}/trace")
    public ResponseEntity<ApiResponse<AdminConversationTraceResponse>> getTrace(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(adminConversationTraceService.getTrace(id)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> softDelete(@PathVariable UUID id) {
        adminConversationService.softDelete(id);
        return ResponseEntity.ok(ApiResponse.success(null));
    }
}
