package com.paperagent.dto;

public record ModelProfileUpsertRequest(
        String id,
        String name,
        String baseUrl,
        String apiKey,
        String chatModel,
        Double temperature,
        Boolean customEmbedding,
        String embeddingBaseUrl,
        String embeddingApiKey,
        String embeddingModel,
        Boolean activate
) {
}
