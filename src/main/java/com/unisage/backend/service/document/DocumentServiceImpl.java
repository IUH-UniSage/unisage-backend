package com.unisage.backend.service.document;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import com.unisage.backend.dto.request.CreateDocumentRequest;
import com.unisage.backend.dto.request.UpdateDocumentRequest;
import com.unisage.backend.dto.request.UpdateDocumentStatusRequest;
import com.unisage.backend.dto.response.CitationDocumentResponse;
import com.unisage.backend.dto.response.DocumentResponse;
import com.unisage.backend.dto.response.DocumentVersionResponse;
import com.unisage.backend.dto.response.PageResponse;
import com.unisage.backend.dto.response.PublicDocumentResponse;
import com.unisage.backend.entity.AccessLevel;
import com.unisage.backend.entity.Category;
import com.unisage.backend.entity.Department;
import com.unisage.backend.entity.Document;
import com.unisage.backend.entity.DocumentVersion;
import com.unisage.backend.entity.User;
import com.unisage.backend.entity.enums.DocStatus;
import com.unisage.backend.exception.AppException;
import com.unisage.backend.exception.ErrorCode;
import com.unisage.backend.predefined.PredefinedRoles;
import com.unisage.backend.integration.AgentIndexClient;
import com.unisage.backend.repository.AccessLevelRepository;
import com.unisage.backend.repository.CategoryRepository;
import com.unisage.backend.repository.DepartmentRepository;
import com.unisage.backend.repository.DocumentRepository;
import com.unisage.backend.repository.DocumentVersionRepository;
import com.unisage.backend.repository.UserDepartmentAccessRepository;
import com.unisage.backend.repository.UserRepository;
import com.unisage.backend.service.file.FileService;
import com.unisage.backend.utils.SearchPatterns;
import com.unisage.backend.utils.SecurityUtil;

import jakarta.persistence.criteria.Predicate;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class DocumentServiceImpl implements DocumentService {

    private final DocumentRepository documentRepository;
    private final DepartmentRepository departmentRepository;
    private final CategoryRepository categoryRepository;
    private final UserRepository userRepository;
    private final AccessLevelRepository accessLevelRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final UserDepartmentAccessRepository userDepartmentAccessRepository;
    private final SecurityUtil securityUtil;
    private final FileService fileService;
    private final AgentIndexClient agentIndexClient;

    @Override
    @Transactional
    public DocumentResponse createDocument(CreateDocumentRequest request) {
        UUID userId = securityUtil.getCurrentUserId();
        User uploader = userRepository.findById(userId)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

        validatePublicAccessLevelConsistency(request.isPublic(), request.minAccessLevelId());

        AccessLevel minAccessLevel = resolveMinAccessLevel(request.minAccessLevelId(), uploader);

        Department docPackage = null;
        if (request.docPackageId() != null) {
            docPackage = departmentRepository.findById(request.docPackageId())
                    .orElseThrow(() -> new AppException(ErrorCode.DEPARTMENT_NOT_FOUND));
        }

        Category category = null;
        if (request.categoryId() != null) {
            category = categoryRepository.findById(request.categoryId())
                    .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));
        }

        String sourceUrl = request.sourceUrl();
        if (request.file() != null && !request.file().isEmpty()) {
            sourceUrl = fileService.upload(request.file());
        }

        Document document = Document.builder()
                .docPackage(docPackage)
                .category(category)
                .title(request.title())
                .sourceUrl(sourceUrl)
                .fileType(request.fileType())
                .minAccessLevel(minAccessLevel)
                .status(DocStatus.PENDING)
                .isPublic(request.isPublic())
                .ingestedBy(uploader)
                .version(1)
                .build();

        document = documentRepository.save(document);
        return mapToResponse(document);
    }

    @Override
    @Transactional
    public DocumentResponse updateDocument(UUID id, UpdateDocumentRequest request) {
        Document document = documentRepository.findById(id)
                .filter(d -> d.getDeletedAt() == null)
                .orElseThrow(() -> new AppException(ErrorCode.DOCUMENT_NOT_FOUND));
        IndexedAccess accessBefore = IndexedAccess.of(document);
        String sourceBefore = document.getSourceUrl();
        String changeReason = normalizeChangeReason(request.changeReason());

        if (request.docPackageId() != null) {
            Department docPackage = departmentRepository.findById(request.docPackageId())
                    .orElseThrow(() -> new AppException(ErrorCode.DEPARTMENT_NOT_FOUND));
            document.setDocPackage(docPackage);
        }

        if (request.categoryId() != null) {
            Category category = categoryRepository.findById(request.categoryId())
                    .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));
            document.setCategory(category);
        }

        if (request.title() != null) {
            document.setTitle(request.title());
        }

        if (request.file() != null && !request.file().isEmpty()) {
            if (document.getSourceUrl() != null) {
                UUID userId = securityUtil.getCurrentUserId();
                User uploader = userRepository.findById(userId)
                        .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

                DocumentVersion version = DocumentVersion.builder()
                        .document(document)
                        .versionNumber(document.getVersion())
                        .sourceUrl(document.getSourceUrl())
                        .fileType(document.getFileType())
                        .uploadedBy(uploader)
                        .createdAt(LocalDateTime.now())
                        .changeReason(document.getChangeReason())
                        .build();
                documentVersionRepository.save(version);

                document.setVersion(document.getVersion() + 1);
            }

            document.setSourceUrl(fileService.upload(request.file()));
        } else if (request.sourceUrl() != null) {
            document.setSourceUrl(request.sourceUrl());
        }

        if (request.fileType() != null) {
            document.setFileType(request.fileType());
        }

        Boolean effectiveIsPublic = request.isPublic() != null ? request.isPublic() : document.getIsPublic();
        validatePublicAccessLevelConsistency(effectiveIsPublic, request.minAccessLevelId());

        if (Boolean.TRUE.equals(effectiveIsPublic)) {
            document.setMinAccessLevel(null);
        } else if (request.minAccessLevelId() != null) {
            UUID userId = securityUtil.getCurrentUserId();
            User requester = userRepository.findById(userId)
                    .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
            document.setMinAccessLevel(resolveMinAccessLevel(request.minAccessLevelId(), requester));
        }

        if (request.isPublic() != null) {
            document.setIsPublic(request.isPublic());
        }

        if (changeReason != null) {
            document.setChangeReason(changeReason);
        }

        syncIndex(document, accessBefore, sourceBefore);
        document = documentRepository.save(document);
        return mapToResponse(document);
    }

    /**
     * Keeps the agent's vector index in step with the edit (changes/17-10-2026-Embedding-Reindex
     * R2). A new file makes every point stale: drop them and mark the document OUTDATED so it is
     * ingested again. An access change rewrites the points' payload in place. Called inside the
     * transaction, so an agent failure rolls the edit back rather than leaving a payload that grants
     * the wrong people access.
     */
    private void syncIndex(Document document, IndexedAccess accessBefore, String sourceBefore) {
        if (!Objects.equals(sourceBefore, document.getSourceUrl())) {
            agentIndexClient.deleteIndex(document.getId());
            if (document.getStatus() != DocStatus.PENDING) {
                document.setStatus(DocStatus.OUTDATED);
            }
            return;
        }
        IndexedAccess accessAfter = IndexedAccess.of(document);
        if (document.getStatus() != DocStatus.PENDING && !accessAfter.equals(accessBefore)) {
            agentIndexClient.updateIndexMetadata(
                    document.getId(), accessAfter.departmentId(), accessAfter.accessLevel(), accessAfter.isPublic());
        }
    }

    /** The fields the agent copies into every point's payload — same derivation as the ingest wizard. */
    private record IndexedAccess(UUID departmentId, int accessLevel, boolean isPublic) {
        static IndexedAccess of(Document document) {
            return new IndexedAccess(
                    document.getDocPackage() != null ? document.getDocPackage().getId() : null,
                    document.getMinAccessLevel() != null ? document.getMinAccessLevel().getLevel() : 0,
                    Boolean.TRUE.equals(document.getIsPublic()));
        }
    }

    @Override
    @Transactional
    public DocumentResponse updateStatus(UUID id, UpdateDocumentStatusRequest request) {
        Document document = documentRepository.findById(id)
                .filter(d -> d.getDeletedAt() == null)
                .orElseThrow(() -> new AppException(ErrorCode.DOCUMENT_NOT_FOUND));

        document.setStatus(request.status());
        document = documentRepository.save(document);
        return mapToResponse(document);
    }

    @Override
    public DocumentResponse getById(UUID id) {
        Document document = documentRepository.findById(id)
                .filter(d -> d.getDeletedAt() == null)
                .orElseThrow(() -> new AppException(ErrorCode.DOCUMENT_NOT_FOUND));
        return mapToResponse(document);
    }

    @Override
    @Transactional
    public CitationDocumentResponse getCitationById(UUID id) {
        Document document = documentRepository.findById(id)
                .filter(d -> d.getDeletedAt() == null)
                .orElseThrow(() -> new AppException(ErrorCode.DOCUMENT_NOT_FOUND));
        if (!canViewCitation(document)) {
            throw new AppException(ErrorCode.DOCUMENT_VIEW_FORBIDDEN);
        }
        return CitationDocumentResponse.builder()
                .id(document.getId())
                .title(document.getTitle())
                .fileType(document.getFileType())
                .fileName(toDisplayFileName(document.getSourceUrl()))
                .fileUrl(resolveFileUrl(document))
                .build();
    }

    /** Object keys are stored as {@code <uuid>_<original name>}; show only the original name. */
    private static String toDisplayFileName(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            return null;
        }
        String name = objectKey.substring(objectKey.lastIndexOf('/') + 1);
        return name.replaceFirst("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}_", "");
    }

    @Override
    @Transactional
    public List<PublicDocumentResponse> getPublicLibrary() {
        return documentRepository.findPublicLibrary(DocumentRepository.PUBLIC_LIBRARY_STATUSES).stream()
                .map(d -> PublicDocumentResponse.builder()
                        .id(d.getId())
                        .title(d.getTitle())
                        .fileType(d.getFileType())
                        .categoryName(d.getCategory() != null ? d.getCategory().getName() : null)
                        .departmentName(departmentLabel(d.getDocPackage()))
                        .updatedAt(d.getUpdatedAt())
                        .build())
                .toList();
    }

    /** {@code name} is the department's code (KHOA_CNTT); the readable name is its description. */
    private static String departmentLabel(Department department) {
        if (department == null) {
            return null;
        }
        String description = department.getDescription();
        return description == null || description.isBlank() ? department.getName() : description;
    }

    @Override
    public PageResponse<List<DocumentResponse>> getAll(String q, DocStatus status, UUID categoryId,
                                                       UUID departmentId, Pageable pageable) {
        Page<Document> page = documentRepository.findAll(
                documentFilter(q, status, categoryId, departmentId), pageable);
        return PageResponse.fromPage(page, this::mapToResponse);
    }

    /**
     * Soft-deleted rows never show; every other filter is optional. {@code q} matches the title or
     * the file name: an upload's {@code sourceUrl} is its object key {@code <uuid>_<original name>}.
     */
    static Specification<Document> documentFilter(String q, DocStatus status, UUID categoryId,
                                                          UUID departmentId) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.isNull(root.get("deletedAt")));
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (categoryId != null) {
                predicates.add(cb.equal(root.get("category").get("id"), categoryId));
            }
            if (departmentId != null) {
                predicates.add(cb.equal(root.get("docPackage").get("id"), departmentId));
            }
            Predicate matchesQuery = SearchPatterns.anyContains(
                    cb, q, root.get("title"), root.get("sourceUrl"));
            if (matchesQuery != null) {
                predicates.add(matchesQuery);
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    @Override
    @Transactional
    public void softDelete(UUID id) {
        Document document = documentRepository.findById(id)
                .filter(d -> d.getDeletedAt() == null)
                .orElseThrow(() -> new AppException(ErrorCode.DOCUMENT_NOT_FOUND));
        document.setDeletedAt(LocalDateTime.now());
        documentRepository.save(document);
        // Retrieval does not know about deletedAt: the points must go, or the document keeps answering.
        agentIndexClient.deleteIndex(document.getId());
    }

    @Override
    public List<DocumentVersionResponse> getVersionHistory(UUID documentId) {
        documentRepository.findById(documentId)
                .filter(d -> d.getDeletedAt() == null)
                .orElseThrow(() -> new AppException(ErrorCode.DOCUMENT_NOT_FOUND));

        List<DocumentVersion> versions = documentVersionRepository
                .findByDocumentIdOrderByVersionNumberDesc(documentId);

        return versions.stream()
                .map(v -> DocumentVersionResponse.builder()
                        .id(v.getId())
                        .versionNumber(v.getVersionNumber())
                        .fileType(v.getFileType())
                        .fileName(toDisplayFileName(v.getSourceUrl()))
                        .fileUrl(fileService.getPresignedUrl(v.getSourceUrl()))
                        .uploadedByUserId(v.getUploadedBy() != null ? v.getUploadedBy().getId() : null)
                        .uploadedByName(v.getUploadedBy() != null ? v.getUploadedBy().getFullName() : null)
                        .createdAt(v.getCreatedAt())
                        .changeReason(v.getChangeReason())
                        .build())
                .toList();
    }

    private static final int CHANGE_REASON_MAX_LENGTH = 500;

    private static String normalizeChangeReason(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > CHANGE_REASON_MAX_LENGTH) {
            throw new AppException(ErrorCode.VALIDATION_ERROR,
                    java.util.Map.of("changeReason", "Lý do chỉnh sửa tối đa " + CHANGE_REASON_MAX_LENGTH + " ký tự."));
        }
        return trimmed;
    }

    /**
     * A public document has no access-level gate — mirrors the
     * {@code documents_public_access_level_check} DB constraint (see V19 migration).
     */
    private void validatePublicAccessLevelConsistency(Boolean isPublic, UUID minAccessLevelId) {
        if (Boolean.TRUE.equals(isPublic) && minAccessLevelId != null) {
            throw new AppException(ErrorCode.DOCUMENT_PUBLIC_ACCESS_LEVEL_CONFLICT);
        }
    }

    /**
     * Resolves the requested AccessLevel (if any) and enforces that the requester's own
     * access level clears it — shared by createDocument() and updateDocument().
     */
    private AccessLevel resolveMinAccessLevel(UUID minAccessLevelId, User requester) {
        AccessLevel minAccessLevel = null;
        if (minAccessLevelId != null) {
            minAccessLevel = accessLevelRepository.findById(minAccessLevelId)
                    .orElseThrow(() -> new AppException(ErrorCode.ACCESS_LEVEL_NOT_FOUND));
        }
        int requiredLevel = minAccessLevel != null ? minAccessLevel.getLevel() : 0;
        int effectiveLevel = requester.getAccessLevel() != null ? requester.getAccessLevel().getLevel() : 0;
        if (effectiveLevel < requiredLevel) {
            throw new AppException(ErrorCode.DOCUMENT_PERMISSION_FORBIDDEN);
        }
        return minAccessLevel;
    }

    /**
     * Same rule the agent applies to Qdrant chunks: a public document is open to everyone, guests
     * included; a private one needs SUPER_ADMIN (the {@code *} wildcard of the JWT's
     * {@code department_access}) or a department access row for the document's department whose
     * level clears {@code minAccessLevel}.
     */
    private boolean canViewCitation(Document document) {
        if (Boolean.TRUE.equals(document.getIsPublic())) {
            return true;
        }
        UUID userId = securityUtil.getCurrentUserIdOrNull();
        if (userId == null) {
            return false;
        }
        User requester = userRepository.findById(userId).orElse(null);
        if (requester == null) {
            return false;
        }
        if (requester.getRole() != null && PredefinedRoles.SUPER_ADMIN.equals(requester.getRole().getName())) {
            return true;
        }
        if (document.getDocPackage() == null) {
            return false;
        }
        int required = document.getMinAccessLevel() != null ? document.getMinAccessLevel().getLevel() : 0;
        return userDepartmentAccessRepository.findAccessLevel(userId, document.getDocPackage().getId())
                .map(level -> level >= required)
                .orElse(false);
    }

    private String resolveFileUrl(Document document) {
        if (document.getSourceUrl() == null) {
            return null;
        }
        return fileService.getPresignedUrl(document.getSourceUrl());
    }

    private DocumentResponse mapToResponse(Document document) {
        return DocumentResponse.builder()
                .id(document.getId())
                .title(document.getTitle())
                .sourceUrl(document.getSourceUrl())
                .fileUrl(resolveFileUrl(document))
                .fileType(document.getFileType())
                .status(document.getStatus())
                .isPublic(document.getIsPublic())
                .minAccessLevelId(document.getMinAccessLevel() != null ? document.getMinAccessLevel().getId() : null)
                .minAccessLevel(document.getMinAccessLevel() != null ? document.getMinAccessLevel().getLevel() : null)
                .version(document.getVersion())
                .changeReason(document.getChangeReason())
                .departmentId(document.getDocPackage() != null ? document.getDocPackage().getId() : null)
                .departmentName(document.getDocPackage() != null ? document.getDocPackage().getName() : null)
                .categoryId(document.getCategory() != null ? document.getCategory().getId() : null)
                .categoryName(document.getCategory() != null ? document.getCategory().getName() : null)
                .ingestedByUserId(document.getIngestedBy() != null ? document.getIngestedBy().getId() : null)
                .isActive(document.getIsActive())
                .deletedAt(document.getDeletedAt())
                .createdAt(document.getCreatedAt())
                .createdBy(document.getCreatedBy() != null ? document.getCreatedBy().getId().toString() : null)
                .createdByName(document.getCreatedBy() != null ? document.getCreatedBy().getFullName() : null)
                .updatedAt(document.getUpdatedAt())
                .updatedBy(document.getUpdatedBy() != null ? document.getUpdatedBy().getId().toString() : null)
                .updatedByName(document.getUpdatedBy() != null ? document.getUpdatedBy().getFullName() : null)
                .build();
    }
}
