package com.unisage.backend.service.conversation;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import com.unisage.backend.audit.Auditable;
import com.unisage.backend.dto.response.AdminConversationDetailResponse;
import com.unisage.backend.dto.response.AdminConversationResponse;
import com.unisage.backend.dto.response.MessageResponse;
import com.unisage.backend.dto.response.PageResponse;
import com.unisage.backend.entity.Conversation;
import com.unisage.backend.entity.Message;
import com.unisage.backend.entity.User;
import com.unisage.backend.entity.enums.AuditAction;
import com.unisage.backend.entity.enums.ResourceType;
import com.unisage.backend.exception.AppException;
import com.unisage.backend.exception.ErrorCode;
import com.unisage.backend.repository.ConversationRepository;
import com.unisage.backend.repository.ConversationShareRepository;
import com.unisage.backend.repository.MessageRepository;
import com.unisage.backend.utils.SearchPatterns;

import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AdminConversationServiceImpl implements AdminConversationService {

    private final ConversationRepository conversationRepository;
    private final ConversationShareRepository conversationShareRepository;
    private final MessageRepository messageRepository;

    @Override
    @Transactional
    public PageResponse<List<AdminConversationResponse>> search(
            String search, Boolean guest, Boolean deleted, Pageable pageable) {
        Page<Conversation> page = conversationRepository.findAll(buildSpec(search, guest, deleted), pageable);
        // One count query for the whole page instead of one per row.
        List<UUID> ids = page.getContent().stream().map(Conversation::getId).toList();
        Map<UUID, Long> counts = ids.isEmpty() ? Map.of()
                : messageRepository.countByConversationIds(ids).stream()
                        .collect(Collectors.toMap(row -> (UUID) row[0], row -> (Long) row[1]));
        return PageResponse.fromPage(page, c -> toResponse(c, counts.getOrDefault(c.getId(), 0L)));
    }

    @Override
    @Transactional
    public AdminConversationDetailResponse getById(UUID id) {
        Conversation conversation = find(id);
        List<MessageResponse> messages = messageRepository.findByConversationIdOrderByCreatedAtAsc(id).stream()
                .map(message -> toMessage(id, message))
                .toList();
        return new AdminConversationDetailResponse(toResponse(conversation, messages.size()), messages);
    }

    @Override
    @Transactional
    @Auditable(action = AuditAction.DELETE, resourceType = ResourceType.CONVERSATION)
    public void softDelete(UUID id) {
        Conversation conversation = find(id);
        if (conversation.getDeletedAt() != null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        conversation.setDeletedAt(now);
        conversation.setIsActive(false);
        conversationRepository.save(conversation);
        conversationShareRepository.revokeAllByConversationId(id, now);
    }

    private Conversation find(UUID id) {
        return conversationRepository.findById(id)
                .orElseThrow(() -> new AppException(ErrorCode.CONVERSATION_NOT_FOUND));
    }

    private Specification<Conversation> buildSpec(String search, Boolean guest, Boolean deleted) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (guest != null) {
                predicates.add(guest ? cb.isNull(root.get("user")) : cb.isNotNull(root.get("user")));
            }
            if (deleted != null) {
                predicates.add(deleted ? cb.isNotNull(root.get("deletedAt")) : cb.isNull(root.get("deletedAt")));
            }
            if (search != null && !search.isBlank()) {
                // LEFT join so a guest conversation can still match on its title.
                Join<Conversation, User> user = root.join("user", JoinType.LEFT);
                Expression<String> first = cb.coalesce(user.<String>get("firstName"), "");
                Expression<String> last = cb.coalesce(user.<String>get("lastName"), "");
                Expression<String> fullName = cb.concat(cb.concat(first, " "), last);
                predicates.add(SearchPatterns.anyContains(cb, search,
                        root.<String>get("title"), fullName,
                        user.<String>get("code"), user.<String>get("email")));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    private AdminConversationResponse toResponse(Conversation conversation, long messageCount) {
        User owner = conversation.getUser();
        return AdminConversationResponse.builder()
                .id(conversation.getId())
                .title(conversation.getTitle())
                .guest(owner == null)
                .ownerId(owner != null ? owner.getId() : null)
                .ownerName(owner != null ? owner.getFullName() : null)
                .ownerCode(owner != null ? owner.getCode() : null)
                .ownerEmail(owner != null ? owner.getEmail() : null)
                .messageCount(messageCount)
                .createdAt(conversation.getCreatedAt())
                .updatedAt(conversation.getUpdatedAt())
                .deletedAt(conversation.getDeletedAt())
                .build();
    }

    private MessageResponse toMessage(UUID conversationId, Message message) {
        return MessageResponse.builder()
                .id(message.getId())
                .conversationId(conversationId)
                .role(message.getRole())
                .content(message.getContent())
                .status(message.getStatus())
                .citations(message.getCitations())
                .metadata(message.getMetadata())
                .responseTimeMs(message.getResponseTimeMs())
                .createdAt(message.getCreatedAt())
                .build();
    }
}
