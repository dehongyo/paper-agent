package com.paperagent.dto;

public record ModelConfigRequest(
        String baseUrl,
        String apiKey,
        String chatModel,
        Double temperature,
        Boolean customEmbedding,
        String embeddingBaseUrl,
        String embeddingApiKey,
        String embeddingModel
) {
}
