package com.unisage.backend.service.conversation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.unisage.backend.dto.response.AdminConversationTraceResponse;
import com.unisage.backend.dto.response.AdminConversationTraceResponse.AccessReason;
import com.unisage.backend.dto.response.AdminConversationTraceResponse.AnswerUsage;
import com.unisage.backend.dto.response.AdminConversationTraceResponse.Step;
import com.unisage.backend.dto.response.AdminConversationTraceResponse.AnswerTrace;
import com.unisage.backend.dto.response.AdminConversationTraceResponse.DepartmentGrant;
import com.unisage.backend.dto.response.AdminConversationTraceResponse.DocumentAccess;
import com.unisage.backend.dto.response.AdminConversationTraceResponse.Owner;
import com.unisage.backend.entity.Conversation;
import com.unisage.backend.entity.Department;
import com.unisage.backend.entity.Document;
import com.unisage.backend.entity.Message;
import com.unisage.backend.entity.MessageTrace;
import com.unisage.backend.entity.RequestUsageLine;
import com.unisage.backend.entity.RequestUsageLog;
import com.unisage.backend.entity.User;
import com.unisage.backend.exception.AppException;
import com.unisage.backend.exception.ErrorCode;
import com.unisage.backend.predefined.PredefinedRoles;
import com.unisage.backend.repository.ConversationRepository;
import com.unisage.backend.repository.DocumentRepository;
import com.unisage.backend.repository.MessageRepository;
import com.unisage.backend.repository.MessageTraceRepository;
import com.unisage.backend.repository.RequestUsageLineRepository;
import com.unisage.backend.repository.RequestUsageLogRepository;
import com.unisage.backend.repository.UserDepartmentAccessRepository;

import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AdminConversationTraceService {

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final MessageTraceRepository messageTraceRepository;
    private final DocumentRepository documentRepository;
    private final UserDepartmentAccessRepository userDepartmentAccessRepository;
    private final RequestUsageLogRepository requestUsageLogRepository;
    private final RequestUsageLineRepository requestUsageLineRepository;

    @Transactional
    public AdminConversationTraceResponse getTrace(UUID conversationId) {
        Conversation conversation = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new AppException(ErrorCode.CONVERSATION_NOT_FOUND));

        List<UUID> messageIds = messageRepository.findByConversationIdOrderByCreatedAtAsc(conversationId)
                .stream().map(Message::getId).toList();
        Map<UUID, MessageTrace> traces = messageTraceRepository.findAllById(messageIds).stream()
                .collect(Collectors.toMap(MessageTrace::getMessageId, Function.identity()));
        // In conversation order.
        List<AnswerTrace> answers = messageIds.stream()
                .map(traces::get)
                .filter(trace -> trace != null)
                .map(trace -> new AnswerTrace(trace.getMessageId(), trace.getTraceId(),
                        trace.getChunks(), trace.getWebSources()))
                .toList();

        Owner owner = ownerOf(conversation.getUser());
        return new AdminConversationTraceResponse(
                owner, answers, documentsOf(answers, owner), usagesOf(messageIds));
    }

    private List<AnswerUsage> usagesOf(List<UUID> messageIds) {
        if (messageIds.isEmpty()) {
            return List.of();
        }
        List<RequestUsageLog> logs = requestUsageLogRepository.findByAssistantMessageIdIn(messageIds);
        if (logs.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<RequestUsageLine>> lines = requestUsageLineRepository
                .findByUsageLogIdInOrderBySeq(logs.stream().map(RequestUsageLog::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(line -> line.getUsageLog().getId()));
        return logs.stream()
                .map(log -> new AnswerUsage(
                        log.getAssistantMessage().getId(),
                        log.getTotalInputTokens(),
                        log.getTotalOutputTokens(),
                        log.getTotalCostUsd(),
                        log.getLatencyMs(),
                        lines.getOrDefault(log.getId(), List.of()).stream()
                                .map(line -> new Step(line.getNodeName(), line.getModelName(),
                                        line.getInputTokens(), line.getOutputTokens(), line.getLatencyMs(),
                                        line.getStatus(), line.getErrorCode()))
                                .toList()))
                .toList();
    }

    /** Mirrors AuthServiceImpl's department_access claim: exact departments, SUPER_ADMIN sees all. */
    private Owner ownerOf(User user) {
        if (user == null) {
            return Owner.builder().guest(true).departments(List.of()).build();
        }
        String roleName = user.getRole() != null ? user.getRole().getName() : null;
        List<DepartmentGrant> grants = userDepartmentAccessRepository.findByUserId(user.getId()).stream()
                .filter(access -> access.getAccessLevel() != null)
                .map(access -> new DepartmentGrant(access.getDepartment().getId(),
                        departmentLabel(access.getDepartment()), access.getAccessLevel().getLevel()))
                .toList();
        return Owner.builder()
                .guest(false)
                .roleName(roleName)
                .superAdmin(PredefinedRoles.SUPER_ADMIN.equals(roleName))
                .departments(grants)
                .build();
    }

    private List<DocumentAccess> documentsOf(List<AnswerTrace> answers, Owner owner) {
        Set<UUID> ids = new LinkedHashSet<>();
        for (AnswerTrace answer : answers) {
            for (Map<String, Object> chunk : answer.chunks()) {
                UUID id = parseUuid(chunk.get("documentId"));
                if (id != null) {
                    ids.add(id);
                }
            }
        }
        Map<UUID, Document> documents = new LinkedHashMap<>();
        documentRepository.findAllById(ids).forEach(d -> documents.put(d.getId(), d));

        List<DocumentAccess> result = new ArrayList<>();
        for (UUID id : ids) {
            Document document = documents.get(id);
            result.add(document == null
                    ? DocumentAccess.builder().documentId(id).found(false).allowed(false)
                            .reason(AccessReason.DOCUMENT_NOT_FOUND).build()
                    : accessOf(document, owner));
        }
        return result;
    }

    /** Same rule as the agent's retrieval pre-filter (build_access_filter). */
    private DocumentAccess accessOf(Document document, Owner owner) {
        Department department = document.getDocPackage();
        int required = document.getMinAccessLevel() != null ? document.getMinAccessLevel().getLevel() : 0;
        boolean isPublic = Boolean.TRUE.equals(document.getIsPublic());
        AccessReason reason = reasonFor(isPublic, department, required, owner);
        return DocumentAccess.builder()
                .documentId(document.getId())
                .found(true)
                .title(document.getTitle())
                .departmentId(department != null ? department.getId() : null)
                .departmentName(department != null ? departmentLabel(department) : null)
                .minAccessLevel(document.getMinAccessLevel() != null ? required : null)
                .isPublic(isPublic)
                .status(document.getStatus())
                .deleted(document.getDeletedAt() != null)
                .allowed(reason == AccessReason.PUBLIC || reason == AccessReason.SUPER_ADMIN
                        || reason == AccessReason.DEPARTMENT_GRANTED)
                .reason(reason)
                .build();
    }

    private AccessReason reasonFor(boolean isPublic, Department department, int required, Owner owner) {
        if (isPublic) {
            return AccessReason.PUBLIC;
        }
        if (owner.guest()) {
            return AccessReason.GUEST_NOT_PUBLIC;
        }
        if (owner.superAdmin()) {
            return AccessReason.SUPER_ADMIN;
        }
        return owner.departments().stream()
                .filter(grant -> department != null && grant.departmentId().equals(department.getId()))
                .findFirst()
                .map(grant -> grant.accessLevel() >= required
                        ? AccessReason.DEPARTMENT_GRANTED
                        : AccessReason.LEVEL_TOO_LOW)
                .orElse(AccessReason.NO_DEPARTMENT_GRANT);
    }

    /** {@code name} is the department's code; the readable name is its description. */
    private static String departmentLabel(Department department) {
        String description = department.getDescription();
        return description == null || description.isBlank() ? department.getName() : description;
    }

    private static UUID parseUuid(Object value) {
        if (!(value instanceof String text)) {
            return null;
        }
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
