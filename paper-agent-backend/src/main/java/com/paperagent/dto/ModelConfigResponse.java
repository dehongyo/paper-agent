package com.paperagent.dto;

import java.util.List;

public record ModelConfigResponse(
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
        String source,
        String activeProfileId,
        String activeProfileName,
        String defaultBaseUrl,
        String defaultChatModel,
        String defaultEmbeddingModel,
        boolean defaultHasApiKey,
        String defaultMaskedApiKey,
        List<ModelProfileSummary> profiles
) {
}
