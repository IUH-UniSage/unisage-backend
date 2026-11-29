package com.unisage.backend.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.unisage.backend.dto.request.CreateDocumentRequest;
import com.unisage.backend.dto.request.UpdateDocumentRequest;
import com.unisage.backend.dto.request.UpdateDocumentStatusRequest;
import com.unisage.backend.dto.response.ApiResponse;
import com.unisage.backend.dto.response.CitationDocumentResponse;
import com.unisage.backend.dto.response.DocumentResponse;
import com.unisage.backend.dto.response.DocumentVersionResponse;
import com.unisage.backend.dto.response.PageResponse;
import com.unisage.backend.dto.response.PublicDocumentResponse;
import com.unisage.backend.entity.enums.DocStatus;
import com.unisage.backend.service.document.DocumentService;
import com.unisage.backend.utils.MultipartRequestValidator;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/documents")
@RequiredArgsConstructor
public class DocumentController {

    private static final String FILE_FIELD_NAME = "file";

    private final DocumentService documentService;
    private final MultipartRequestValidator multipartRequestValidator;

    @PostMapping
    public ResponseEntity<ApiResponse<DocumentResponse>> createDocument(
            @ModelAttribute CreateDocumentRequest request, HttpServletRequest servletRequest) {
        multipartRequestValidator.validateSingleFile(servletRequest, FILE_FIELD_NAME);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(documentService.createDocument(request)));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ApiResponse<DocumentResponse>> updateDocument(
            @PathVariable UUID id, @ModelAttribute UpdateDocumentRequest request,
            HttpServletRequest servletRequest) {
        multipartRequestValidator.validateSingleFile(servletRequest, FILE_FIELD_NAME);
        return ResponseEntity.ok(ApiResponse.success(documentService.updateDocument(id, request)));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<ApiResponse<DocumentResponse>> updateDocumentStatus(
            @PathVariable UUID id, @Valid @RequestBody UpdateDocumentStatusRequest request) {
        return ResponseEntity.ok(ApiResponse.success(documentService.updateStatus(id, request)));
    }

    @GetMapping("/public")
    public ResponseEntity<ApiResponse<List<PublicDocumentResponse>>> getPublicLibrary() {
        return ResponseEntity.ok(ApiResponse.success(documentService.getPublicLibrary()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<DocumentResponse>> getDocument(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(documentService.getById(id)));
    }

    @GetMapping("/{id}/versions")
    public ResponseEntity<ApiResponse<List<DocumentVersionResponse>>> getDocumentVersions(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(documentService.getVersionHistory(id)));
    }

    @GetMapping("/{id}/citation")
    public ResponseEntity<ApiResponse<CitationDocumentResponse>> getCitationDocument(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(documentService.getCitationById(id)));
    }

    /**
     * {@code q} matches the title (case- and accent-insensitive); all filters are optional.
     * {@code departmentId} is the document's department (docPackage).
     */
    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<List<DocumentResponse>>>> getAllDocuments(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) DocStatus status,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) UUID departmentId,
            // Newest first, like every other list: without a sort Postgres returns heap order and
            // a fresh upload lands on the last page.
            @PageableDefault(sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(ApiResponse.success(
                documentService.getAll(q, status, categoryId, departmentId, pageable)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteDocument(@PathVariable UUID id) {
        documentService.softDelete(id);
        return ResponseEntity.ok(ApiResponse.success(null));
    }
}
