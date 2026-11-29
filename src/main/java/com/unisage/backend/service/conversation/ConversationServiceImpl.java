package com.unisage.backend.service.conversation;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.unisage.backend.dto.request.CreateConversationRequest;
import com.unisage.backend.dto.response.ConversationResponse;
import com.unisage.backend.entity.Conversation;
import com.unisage.backend.entity.GuestSession;
import com.unisage.backend.entity.User;
import com.unisage.backend.exception.AppException;
import com.unisage.backend.exception.ErrorCode;
import com.unisage.backend.repository.ConversationRepository;
import com.unisage.backend.repository.ConversationShareRepository;
import com.unisage.backend.repository.UserRepository;

import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ConversationServiceImpl implements ConversationService {

    private final ConversationRepository conversationRepository;
    private final UserRepository userRepository;
    private final ConversationShareRepository conversationShareRepository;

    @Override
    @Transactional
    public ConversationResponse create(CreateConversationRequest request, UUID userId, GuestSession guestSession) {
        User user = null;
        if (userId != null) {
            user = userRepository.findById(userId)
                    .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        }

        Conversation conversation = Conversation.builder()
                .user(user)
                .guestSession(user == null ? guestSession : null)
                .title(request.title())
                .build();

        conversation = conversationRepository.save(conversation);
        return toResponse(conversation);
    }

    @Override
    @Transactional
    public void recordClient(UUID conversationId, String ip, String userAgent) {
        conversationRepository.recordClient(conversationId, cut(ip, 64), cut(userAgent, 512));
    }

    private static String cut(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    @Override
    public List<ConversationResponse> getByUser(UUID userId) {
        return conversationRepository.findActiveByUserId(userId).stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    @Override
    public List<ConversationResponse> getByGuestSession(GuestSession guestSession) {
        if (guestSession == null) {
            return List.of();
        }
        return conversationRepository.findActiveUnclaimedByGuestSessionId(guestSession.getId()).stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    @Override
    @Transactional
    public int trimToMaxPerOwner(int keep) {
        return conversationRepository.softDeleteBeyondNewestPerOwner(keep);
    }

    @Override
    @Transactional
    public void softDelete(UUID id, UUID callerId) {
        // Someone else's (or a guest's) conversation looks exactly like an unknown id (UNISAGE-107 §4).
        Conversation conversation = conversationRepository.findById(id)
                .filter(c -> callerId != null && c.getUser() != null && callerId.equals(c.getUser().getId()))
                .orElseThrow(() -> new AppException(ErrorCode.CONVERSATION_NOT_FOUND));
        if (conversation.getDeletedAt() != null) {
            return; // already deleted by its owner: a repeated click stays a no-op
        }
        LocalDateTime now = LocalDateTime.now();
        conversation.setDeletedAt(now);
        conversation.setIsActive(false);
        conversationRepository.save(conversation);
        conversationShareRepository.revokeAllByConversationId(conversation.getId(), now);
    }

    @Override
    @Transactional
    public ConversationResponse setPinned(UUID id, UUID callerId, boolean pinned) {
        // Same lookup as softDelete, except a deleted conversation is not found rather than a no-op.
        conversationRepository.findById(id)
                .filter(c -> callerId != null && c.getUser() != null && callerId.equals(c.getUser().getId()))
                .filter(c -> c.getDeletedAt() == null)
                .orElseThrow(() -> new AppException(ErrorCode.CONVERSATION_NOT_FOUND));
        // A bulk UPDATE of pinned_at only, so JPA auditing doesn't bump updated_at (which would move
        // the conversation to the top of the "recent" list on every unpin).
        if (pinned) {
            conversationRepository.pin(id, LocalDateTime.now());
        } else {
            conversationRepository.unpin(id);
        }
        return conversationRepository.findById(id)
                .map(this::toResponse)
                .orElseThrow(() -> new AppException(ErrorCode.CONVERSATION_NOT_FOUND));
    }

    @Override
    @Transactional
    public int softDeleteAll(UUID callerId) {
        if (callerId == null) {
            throw new AppException(ErrorCode.CONVERSATION_NOT_FOUND);
        }
        LocalDateTime now = LocalDateTime.now();
        // Links first: the revoke query selects the conversations that are still live.
        conversationShareRepository.revokeAllOfActiveConversationsByUserId(callerId, now);
        return conversationRepository.softDeleteAllActiveByUserId(callerId, now);
    }

    @Override
    @Transactional
    public ConversationResponse claim(UUID conversationId, UUID userId, GuestSession guestSession) {
        Conversation conversation = conversationRepository.findById(conversationId)
                .filter(c -> c.getDeletedAt() == null)
                .orElseThrow(() -> new AppException(ErrorCode.CONVERSATION_NOT_FOUND));

        if (conversation.getUser() != null) {
            throw new AppException(ErrorCode.CONVERSATION_ALREADY_CLAIMED);
        }

        // Only the browser that created the guest conversation (same guest session cookie) may
        // claim it; anyone else holding the UUID gets the same answer as for an unknown id.
        if (guestSession == null || conversation.getGuestSession() == null
                || !guestSession.getId().equals(conversation.getGuestSession().getId())) {
            throw new AppException(ErrorCode.CONVERSATION_NOT_FOUND);
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

        conversation.setUser(user);
        conversation.setGuestSession(null);
        conversation = conversationRepository.save(conversation);
        return toResponse(conversation);
    }

    private ConversationResponse toResponse(Conversation conversation) {
        return ConversationResponse.builder()
                .id(conversation.getId())
                .userId(conversation.getUser() != null ? conversation.getUser().getId() : null)
                .title(conversation.getTitle())
                .createdAt(conversation.getCreatedAt())
                .updatedAt(conversation.getUpdatedAt())
                .pinnedAt(conversation.getPinnedAt())
                // Reading the id of a lazy proxy doesn't load the share row.
                .sourceShareId(conversation.getSourceShare() != null ? conversation.getSourceShare().getId() : null)
                .build();
    }
}
