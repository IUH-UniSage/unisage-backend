package com.unisage.backend.service.conversation;

import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import com.unisage.backend.audit.Auditable;
import com.unisage.backend.dto.response.AdminConversationDetailResponse;
import com.unisage.backend.dto.response.AdminConversationResponse;
import com.unisage.backend.dto.response.AdminConversationTraceResponse.DepartmentGrant;
import com.unisage.backend.dto.response.AdminMessageHitResponse;
import com.unisage.backend.dto.response.MessageResponse;
import com.unisage.backend.dto.response.PageResponse;
import com.unisage.backend.entity.Conversation;
import com.unisage.backend.entity.Department;
import com.unisage.backend.entity.Message;
import com.unisage.backend.entity.MessageTrace;
import com.unisage.backend.entity.Ticket;
import com.unisage.backend.entity.User;
import com.unisage.backend.entity.UserDepartmentAccess;
import com.unisage.backend.entity.enums.AuditAction;
import com.unisage.backend.entity.enums.MsgRole;
import com.unisage.backend.entity.enums.MsgStatus;
import com.unisage.backend.entity.enums.ResourceType;
import com.unisage.backend.exception.AppException;
import com.unisage.backend.exception.ErrorCode;
import com.unisage.backend.repository.ConversationRepository;
import com.unisage.backend.repository.ConversationShareRepository;
import com.unisage.backend.repository.DepartmentRepository;
import com.unisage.backend.repository.MessageRepository;
import com.unisage.backend.repository.MessageTraceRepository;
import com.unisage.backend.repository.TicketRepository;
import com.unisage.backend.repository.UserDepartmentAccessRepository;
import com.unisage.backend.utils.SearchPatterns;

import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AdminConversationServiceImpl implements AdminConversationService {

    private final ConversationRepository conversationRepository;
    private final ConversationShareRepository conversationShareRepository;
    private final MessageRepository messageRepository;
    private final MessageTraceRepository messageTraceRepository;
    private final DepartmentRepository departmentRepository;
    private final TicketRepository ticketRepository;
    private final UserDepartmentAccessRepository userDepartmentAccessRepository;

    @Override
    @Transactional
    public PageResponse<List<AdminConversationResponse>> search(AdminConversationFilter filter, Pageable pageable) {
        Page<Conversation> page = conversationRepository.findAll(buildSpec(filter), pageable);
        List<AdminConversationResponse> rows = toResponses(page.getContent());
        return PageResponse.fromPageData(page, rows);
    }

    @Override
    @Transactional
    public AdminConversationDetailResponse getById(UUID id) {
        Conversation conversation = find(id);
        List<MessageResponse> messages = messageRepository.findByConversationIdOrderByCreatedAtAsc(id).stream()
                .map(message -> toMessage(id, message))
                .toList();
        return new AdminConversationDetailResponse(toResponses(List.of(conversation)).get(0), messages);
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

    private Specification<Conversation> buildSpec(AdminConversationFilter filter) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (filter.guest() != null) {
                predicates.add(filter.guest() ? cb.isNull(root.get("user")) : cb.isNotNull(root.get("user")));
            }
            if (filter.deleted() != null) {
                predicates.add(filter.deleted()
                        ? cb.isNotNull(root.get("deletedAt")) : cb.isNull(root.get("deletedAt")));
            }
            if (filter.fromDate() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("updatedAt"), filter.fromDate()));
            }
            if (filter.toDate() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("updatedAt"), filter.toDate()));
            }
            if (filter.hasError() != null) {
                Subquery<UUID> failed = query.subquery(UUID.class);
                Root<Message> message = failed.from(Message.class);
                failed.select(message.get("id")).where(
                        cb.equal(message.get("conversation"), root),
                        cb.equal(message.get("status"), MsgStatus.ERROR));
                predicates.add(filter.hasError() ? cb.exists(failed) : cb.not(cb.exists(failed)));
            }
            if (filter.roleName() != null && !filter.roleName().isBlank()) {
                predicates.add(cb.equal(root.join("user").join("role").get("name"), filter.roleName()));
            }
            if (filter.departmentId() != null || filter.accessLevel() != null) {
                Subquery<UUID> granted = query.subquery(UUID.class);
                Root<UserDepartmentAccess> access = granted.from(UserDepartmentAccess.class);
                List<Predicate> grant = new ArrayList<>();
                // A guest has no user id, so never matches.
                grant.add(cb.equal(access.get("user").get("id"), root.get("user").get("id")));
                if (filter.departmentId() != null) {
                    grant.add(access.get("department").get("id").in(withDescendants(filter.departmentId())));
                }
                if (filter.accessLevel() != null) {
                    grant.add(cb.equal(access.get("accessLevel").get("level"), filter.accessLevel()));
                }
                granted.select(access.get("user").get("id")).where(grant.toArray(new Predicate[0]));
                predicates.add(cb.exists(granted));
            }
            if (filter.hasTicket() != null) {
                Subquery<UUID> filed = query.subquery(UUID.class);
                Root<Ticket> ticket = filed.from(Ticket.class);
                filed.select(ticket.get("id"))
                        .where(cb.equal(ticket.get("message").get("conversation"), root));
                predicates.add(filter.hasTicket() ? cb.exists(filed) : cb.not(cb.exists(filed)));
            }
            if (filter.search() != null && !filter.search().isBlank()) {
                predicates.add(matchesSearch(filter.search().trim(), root, query, cb));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    private Predicate matchesSearch(
            String search, Root<Conversation> root, CriteriaQuery<?> query, CriteriaBuilder cb) {
        // LEFT join so a guest conversation can still match on its title.
        Join<Conversation, User> user = root.join("user", JoinType.LEFT);
        Expression<String> first = cb.coalesce(user.<String>get("firstName"), "");
        Expression<String> last = cb.coalesce(user.<String>get("lastName"), "");
        Expression<String> fullName = cb.concat(cb.concat(first, " "), last);

        List<Predicate> any = new ArrayList<>();
        any.add(SearchPatterns.anyContains(cb, search,
                root.<String>get("title"), fullName,
                user.<String>get("code"), user.<String>get("email")));

        Subquery<UUID> inMessages = query.subquery(UUID.class);
        Root<Message> message = inMessages.from(Message.class);
        inMessages.select(message.get("id")).where(
                cb.equal(message.get("conversation"), root),
                matchesMessage(search, message, inMessages, cb));
        any.add(cb.exists(inMessages));

        any.add(cb.equal(root.get("clientIp"), search));
        UUID id = parseUuid(search);
        if (id != null) {
            any.add(cb.equal(root.get("id"), id));
        }
        return cb.or(any.toArray(new Predicate[0]));
    }

    /** Message text (accent-insensitive), or its exact message id or trace id. */
    private Predicate matchesMessage(
            String search, Root<Message> message, AbstractQuery<?> query, CriteriaBuilder cb) {
        List<Predicate> any = new ArrayList<>();
        any.add(SearchPatterns.anyContains(cb, search, message.<String>get("content")));

        Subquery<UUID> traced = query.subquery(UUID.class);
        Root<MessageTrace> trace = traced.from(MessageTrace.class);
        traced.select(trace.get("messageId")).where(cb.equal(trace.get("traceId"), search));
        any.add(message.get("id").in(traced));

        UUID id = parseUuid(search);
        if (id != null) {
            any.add(cb.equal(message.get("id"), id));
        }
        return cb.or(any.toArray(new Predicate[0]));
    }

    @Override
    @Transactional
    public PageResponse<List<AdminMessageHitResponse>> searchMessages(
            String query, UUID conversationId, MsgRole role, Pageable pageable) {
        if (query == null || query.isBlank()) {
            return PageResponse.empty(pageable);
        }
        String search = query.trim();
        Page<Message> page = messageRepository.findAll((root, criteria, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(matchesMessage(search, root, criteria, cb));
            if (conversationId != null) {
                predicates.add(cb.equal(root.get("conversation").get("id"), conversationId));
            }
            if (role != null) {
                predicates.add(cb.equal(root.get("role"), role));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        }, pageable);

        Map<UUID, MessageTrace> traces = messageTraceRepository
                .findAllById(page.getContent().stream().map(Message::getId).toList())
                .stream()
                .collect(Collectors.toMap(MessageTrace::getMessageId, Function.identity()));
        return PageResponse.fromPage(page, message -> {
            Conversation conversation = message.getConversation();
            User owner = conversation.getUser();
            MessageTrace trace = traces.get(message.getId());
            return AdminMessageHitResponse.builder()
                    .messageId(message.getId())
                    .conversationId(conversation.getId())
                    .conversationTitle(conversation.getTitle())
                    .guest(owner == null)
                    .ownerName(owner != null ? owner.getFullName() : null)
                    .ownerCode(owner != null ? owner.getCode() : null)
                    .role(message.getRole())
                    .status(message.getStatus())
                    .snippet(snippet(message.getContent(), search))
                    .traceId(trace != null ? trace.getTraceId() : null)
                    .createdAt(message.getCreatedAt())
                    .build();
        });
    }

    /** About 200 characters around the first match, or from the start when only an id matched. */
    static String snippet(String content, String search) {
        if (content == null) {
            return "";
        }
        // In NFC each accented letter is one char, so the folded text lines up index for index.
        String text = Normalizer.normalize(content, Normalizer.Form.NFC);
        int found = SearchPatterns.fold(text).indexOf(SearchPatterns.fold(search));
        int start = Math.max(0, Math.min(found, text.length()) - 60);
        int end = Math.min(text.length(), start + 200);
        return (start > 0 ? "…" : "") + text.substring(start, end) + (end < text.length() ? "…" : "");
    }

    private static UUID parseUuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Users are granted leaf departments, so a parent stands for everything under it. */
    private Set<UUID> withDescendants(UUID departmentId) {
        Map<UUID, List<UUID>> children = departmentRepository.findAll().stream()
                .filter(d -> d.getParent() != null)
                .collect(Collectors.groupingBy(d -> d.getParent().getId(),
                        Collectors.mapping(Department::getId, Collectors.toList())));
        Set<UUID> found = new HashSet<>();
        Deque<UUID> pending = new ArrayDeque<>(List.of(departmentId));
        while (!pending.isEmpty()) {
            UUID id = pending.pop();
            if (found.add(id)) {
                pending.addAll(children.getOrDefault(id, List.of()));
            }
        }
        return found;
    }

    /** One query per extra fact for the whole page instead of one per row. */
    private List<AdminConversationResponse> toResponses(List<Conversation> conversations) {
        if (conversations.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = conversations.stream().map(Conversation::getId).toList();
        Map<UUID, Long> messages = countsById(messageRepository.countByConversationIds(ids));
        Map<UUID, Long> errors = countsById(
                messageRepository.countByConversationIdsAndStatus(ids, MsgStatus.ERROR));
        Map<UUID, Long> tickets = countsById(ticketRepository.countByConversationIds(ids));
        List<UUID> userIds = conversations.stream()
                .map(Conversation::getUser)
                .filter(Objects::nonNull)
                .map(User::getId)
                .distinct()
                .toList();
        Map<UUID, List<DepartmentGrant>> grants = userIds.isEmpty() ? Map.of()
                : userDepartmentAccessRepository.findByUserIds(userIds).stream()
                        .filter(access -> access.getAccessLevel() != null)
                        .collect(Collectors.groupingBy(access -> access.getUser().getId(),
                                Collectors.mapping(this::toGrant, Collectors.toList())));

        return conversations.stream().map(conversation -> {
            User owner = conversation.getUser();
            return AdminConversationResponse.builder()
                    .id(conversation.getId())
                    .title(conversation.getTitle())
                    .guest(owner == null)
                    .ownerId(owner != null ? owner.getId() : null)
                    .ownerName(owner != null ? owner.getFullName() : null)
                    .ownerCode(owner != null ? owner.getCode() : null)
                    .ownerEmail(owner != null ? owner.getEmail() : null)
                    .ownerRole(owner != null && owner.getRole() != null ? owner.getRole().getName() : null)
                    .ownerDepartments(owner != null ? grants.getOrDefault(owner.getId(), List.of()) : List.of())
                    .messageCount(messages.getOrDefault(conversation.getId(), 0L))
                    .errorCount(errors.getOrDefault(conversation.getId(), 0L))
                    .ticketCount(tickets.getOrDefault(conversation.getId(), 0L))
                    .clientIp(conversation.getClientIp())
                    .userAgent(conversation.getUserAgent())
                    .createdAt(conversation.getCreatedAt())
                    .updatedAt(conversation.getUpdatedAt())
                    .deletedAt(conversation.getDeletedAt())
                    .build();
        }).toList();
    }

    private static Map<UUID, Long> countsById(List<Object[]> rows) {
        return rows.stream().collect(Collectors.toMap(row -> (UUID) row[0], row -> (Long) row[1]));
    }

    private DepartmentGrant toGrant(UserDepartmentAccess access) {
        Department department = access.getDepartment();
        String description = department.getDescription();
        return new DepartmentGrant(department.getId(),
                description == null || description.isBlank() ? department.getName() : description,
                access.getAccessLevel().getLevel());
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
