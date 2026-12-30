package com.paperagent.dto;

import java.util.List;

public record DiscoveryResult(
        String externalId,
        String source,
        String title,
        List<String> authors,
        String year,
        String abstractText,
        String landingUrl,
        String pdfUrl,
        String doi,
        String venue,
        Integer citationCount,
        Boolean openAccess,
        String oaSource,
        List<String> matchedSources
) {
    /**
     * Backward-compatible 9-argument constructor.
     */
    public DiscoveryResult(
            String externalId,
            String source,
            String title,
            List<String> authors,
            String year,
            String abstractText,
            String landingUrl,
            String pdfUrl,
            String doi
    ) {
        this(
                externalId,
                source,
                title,
                authors,
                year,
                abstractText,
                landingUrl,
                pdfUrl,
                doi,
                null,
                null,
                pdfUrl != null && !pdfUrl.isBlank(),
                pdfUrl != null && !pdfUrl.isBlank() ? source : null,
                source != null && !source.isBlank() ? List.of(source) : List.of()
        );
    }
}
