package com.paperagent.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

public record PaperImportRequest(
        @NotBlank(message = "URL 或 DOI 不能为空")
        String urlOrDoi,
        String pdfUrl,
        String title,
        List<String> authors,
        String year,
        String doi,
        String landingUrl,
        String abstractText
) {
    public PaperImportRequest(String urlOrDoi) {
        this(urlOrDoi, null, null, null, null, null, null, null);
    }

    public String safeUrlOrDoi() {
        return urlOrDoi == null ? "" : urlOrDoi.trim();
    }
}
