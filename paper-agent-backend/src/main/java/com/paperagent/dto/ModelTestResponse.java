package com.paperagent.dto;

public record ModelTestResponse(
        boolean success,
        long latencyMs,
        String model,
        String replyPreview,
        String message,
        Boolean embeddingTested,
        Boolean embeddingSuccess,
        Integer embeddingDimensions,
        String embeddingMessage
) {
    public static ModelTestResponse chatOnly(
            boolean success,
            long latencyMs,
            String model,
            String replyPreview,
            String message
    ) {
        return new ModelTestResponse(success, latencyMs, model, replyPreview, message, false, null, null, null);
    }
}
