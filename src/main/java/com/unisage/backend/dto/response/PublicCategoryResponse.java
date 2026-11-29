package com.unisage.backend.dto.response;

/** A category that has something to show in the public library. */
public record PublicCategoryResponse(String name, String description, long documentCount) {}
