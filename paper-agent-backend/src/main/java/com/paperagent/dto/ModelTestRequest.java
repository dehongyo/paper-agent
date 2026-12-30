package com.paperagent.dto;

public record ModelTestRequest(
        String profileId,
        String baseUrl,
        String apiKey,
        String chatModel,
        Boolean customEmbedding,
        String embeddingBaseUrl,
        String embeddingApiKey,
        String embeddingModel
) {
}
