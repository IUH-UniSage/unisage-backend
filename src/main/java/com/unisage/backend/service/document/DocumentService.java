package com.unisage.backend.service.document;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;

import com.unisage.backend.dto.request.CreateDocumentRequest;
import com.unisage.backend.dto.request.UpdateDocumentRequest;
import com.unisage.backend.dto.request.UpdateDocumentStatusRequest;
import com.unisage.backend.dto.response.CitationDocumentResponse;
import com.unisage.backend.dto.response.DocumentResponse;
import com.unisage.backend.dto.response.DocumentVersionResponse;
import com.unisage.backend.dto.response.PageResponse;
import com.unisage.backend.dto.response.PublicDocumentResponse;
import com.unisage.backend.entity.enums.DocStatus;

public interface DocumentService {

    List<PublicDocumentResponse> getPublicLibrary();

    DocumentResponse createDocument(CreateDocumentRequest request);

    DocumentResponse updateDocument(UUID id, UpdateDocumentRequest request);

    DocumentResponse updateStatus(UUID id, UpdateDocumentStatusRequest request);

    DocumentResponse getById(UUID id);

    CitationDocumentResponse getCitationById(UUID id);

    PageResponse<List<DocumentResponse>> getAll(String q, DocStatus status, UUID categoryId, UUID departmentId,
                                                Pageable pageable);

    void softDelete(UUID id);

    List<DocumentVersionResponse> getVersionHistory(UUID documentId);
}
