package com.paperagent.dto;

public record ModelProfileSummary(
        String id,
        String name,
        String baseUrl,
        boolean hasApiKey,
        String maskedApiKey,
        String chatModel,
        Double temperature,
        boolean customEmbedding,
        String embeddingBaseUrl,
        boolean hasEmbeddingApiKey,
        String maskedEmbeddingApiKey,
        String embeddingModel,
        boolean active,
        String updatedAt
) {
}
