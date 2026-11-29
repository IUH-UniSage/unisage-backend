package com.unisage.backend.dto.response;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.unisage.backend.entity.enums.DocStatus;
import com.unisage.backend.entity.enums.UsageRequestStatus;

import lombok.Builder;

/**
 * Why each answer of a conversation said what it said: the retrieval trace the agent stored per
 * answer, who asked, and the visibility of every cited document. Permissions are the ones in the
 * database NOW, not a snapshot from the time of the answer.
 */
public record AdminConversationTraceResponse(
    Owner owner,
    List<AnswerTrace> answers,
    List<DocumentAccess> documents,
    List<AnswerUsage> usages
) {
    /** What producing one answer took, from the cost log: totals and one step per model call. */
    public record AnswerUsage(
        UUID messageId,
        int inputTokens,
        int outputTokens,
        BigDecimal costUsd,
        Integer latencyMs,
        List<Step> steps
    ) {}

    public record Step(
        String node,
        String model,
        int inputTokens,
        int outputTokens,
        Integer latencyMs,
        UsageRequestStatus status,
        String errorCode
    ) {}

    /** The grants retrieval filters with, i.e. what the owner's access token carries. */
    @Builder
    public record Owner(
        boolean guest,
        String roleName,
        boolean superAdmin,
        List<DepartmentGrant> departments
    ) {}

    public record DepartmentGrant(UUID departmentId, String departmentName, int accessLevel) {}

    /** Chunks and web pages exactly as the agent pushed them. */
    public record AnswerTrace(
        UUID messageId,
        String traceId,
        List<Map<String, Object>> chunks,
        List<Map<String, Object>> webSources
    ) {}

    /** {@code found = false}: the trace names a document that no longer exists in the database. */
    @Builder
    public record DocumentAccess(
        UUID documentId,
        boolean found,
        String title,
        UUID departmentId,
        String departmentName,
        Integer minAccessLevel,
        boolean isPublic,
        DocStatus status,
        boolean deleted,
        boolean allowed,
        AccessReason reason
    ) {}

    public enum AccessReason {
        PUBLIC,
        SUPER_ADMIN,
        DEPARTMENT_GRANTED,
        GUEST_NOT_PUBLIC,
        NO_DEPARTMENT_GRANT,
        LEVEL_TOO_LOW,
        DOCUMENT_NOT_FOUND
    }
}
