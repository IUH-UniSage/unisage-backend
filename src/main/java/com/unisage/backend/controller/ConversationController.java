package com.unisage.backend.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.unisage.backend.dto.request.CreateConversationRequest;
import com.unisage.backend.dto.request.PinConversationRequest;
import com.unisage.backend.dto.response.ApiResponse;
import com.unisage.backend.dto.response.ConversationResponse;
import com.unisage.backend.entity.GuestSession;
import com.unisage.backend.service.conversation.ConversationService;
import com.unisage.backend.service.guestsession.GuestSessionService;
import com.unisage.backend.service.guestsession.GuestSessionService.GuestSessionResolution;
import com.unisage.backend.service.systemconfig.SystemConfigResolver;
import com.unisage.backend.utils.CookieUtil;
import com.unisage.backend.utils.SecurityUtil;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/conversations")
@RequiredArgsConstructor
public class ConversationController {

    private final ConversationService conversationService;
    private final SecurityUtil securityUtil;
    private final GuestSessionService guestSessionService;
    private final CookieUtil cookieUtil;
    private final SystemConfigResolver configResolver;

    @PostMapping
    public ResponseEntity<ApiResponse<ConversationResponse>> create(
            @Valid @RequestBody CreateConversationRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        UUID ownerId = securityUtil.getCurrentUserIdOrNull();

        GuestSession guestSession = null;
        if (ownerId == null) {
            String cookieToken = cookieUtil.extractGuestSessionTokenFromCookie(httpRequest);
            GuestSessionResolution resolution = guestSessionService.resolveOrCreate(cookieToken);
            guestSession = resolution.session();
            writeGuestSessionCookie(httpResponse, resolution.rawToken());
        }

        ConversationResponse created = conversationService.create(request, ownerId, guestSession);
        conversationService.recordClient(
                created.id(), clientIp(httpRequest), httpRequest.getHeader(HttpHeaders.USER_AGENT));
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(created));
    }

    /**
     * The first hop of {@code X-Forwarded-For} (the gateway sets it), like the agent resolves it.
     * A client can forge it, so it is shown to administrators and never used to decide anything.
     */
    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    /**
     * The caller's own conversations; identity comes from the JWT. {@code userId} is still accepted
     * because unisage-web sends it, but it is ignored (UNISAGE-107 §4) - it used to let anyone list
     * anyone's conversations.
     */
    @GetMapping
    public ResponseEntity<ApiResponse<List<ConversationResponse>>> getByUser(
            @RequestParam(name = "userId", required = false) String ignoredUserId) {
        UUID callerId = securityUtil.getCurrentUserId();
        return ResponseEntity.ok(ApiResponse.success(conversationService.getByUser(callerId)));
    }

    /**
     * Guest-only equivalent of {@link #getByUser}. Identity comes exclusively from the
     * {@code guest_session_id} cookie — never from a client-supplied id — and never mints a new
     * session: a missing/invalid/expired cookie simply yields an empty list.
     */
    @GetMapping("/guest")
    public ResponseEntity<ApiResponse<List<ConversationResponse>>> getByGuestSession(HttpServletRequest httpRequest) {
        String cookieToken = cookieUtil.extractGuestSessionTokenFromCookie(httpRequest);
        GuestSession guestSession = guestSessionService.resolveReadOnly(cookieToken).orElse(null);
        return ResponseEntity.ok(ApiResponse.success(conversationService.getByGuestSession(guestSession)));
    }

    /**
     * "Xóa tất cả" in the chat sidebar: soft-deletes every conversation of the caller (identity
     * from the JWT). Returns the number deleted.
     */
    @DeleteMapping("/delete-batch")
    public ResponseEntity<ApiResponse<Integer>> softDeleteAll() {
        return ResponseEntity.ok(ApiResponse.success(
                conversationService.softDeleteAll(securityUtil.getCurrentUserId())));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> softDelete(@PathVariable UUID id) {
        conversationService.softDelete(id, securityUtil.getCurrentUserId());
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    /**
     * "Ghim" in the chat sidebar: {@code {"pinned": true|false}}. Owner only (identity from the
     * JWT); pinning does not change {@code updatedAt}.
     */
    @PatchMapping("/{id}/pin")
    public ResponseEntity<ApiResponse<ConversationResponse>> setPinned(
            @PathVariable UUID id, @Valid @RequestBody PinConversationRequest request) {
        return ResponseEntity.ok(ApiResponse.success(
                conversationService.setPinned(id, securityUtil.getCurrentUserId(), request.pinned())));
    }

    @PatchMapping("/{id}/claim")
    public ResponseEntity<ApiResponse<ConversationResponse>> claim(@PathVariable UUID id, HttpServletRequest httpRequest) {
        UUID userId = securityUtil.getCurrentUserId();
        // Read-only: claiming must not mint or extend a guest session.
        String cookieToken = cookieUtil.extractGuestSessionTokenFromCookie(httpRequest);
        GuestSession guestSession = guestSessionService.resolveReadOnly(cookieToken).orElse(null);
        return ResponseEntity.ok(ApiResponse.success(conversationService.claim(id, userId, guestSession)));
    }

    private void writeGuestSessionCookie(HttpServletResponse httpResponse, String rawToken) {
        // Same live setting GuestSessionServiceImpl uses for expiresAt, so the cookie never outlives
        // (or dies before) the session row an admin-edited TTL produces.
        int ttlDays = configResolver.getInt("maintenance.guest_session.ttl_days", 30);
        long maxAgeMs = ttlDays * 24L * 60 * 60 * 1000;
        ResponseCookie cookie = cookieUtil.createGuestSessionCookie(rawToken, maxAgeMs);
        httpResponse.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
