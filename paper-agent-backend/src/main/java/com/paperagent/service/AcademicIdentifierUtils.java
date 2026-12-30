package com.paperagent.service;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared identifier normalization utilities for DOI, arXiv ID, PMID, and title deduplication.
 */
public final class AcademicIdentifierUtils {

    private static final Pattern DOI_PATTERN = Pattern.compile("(10\\.\\d{4,9}/[-._;()/:A-Za-z0-9]+)");
    private static final Pattern ARXIV_ID_PATTERN = Pattern.compile(
            "(?:arxiv\\.org/(?:abs|pdf)/|10\\.48550/arxiv\\.|^arxiv:)(\\d{4}\\.\\d{4,5}|[a-z\\-]+/\\d{7})(?:v\\d+)?(?:\\.pdf)?",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern BARE_ARXIV_PATTERN = Pattern.compile("^(\\d{4}\\.\\d{4,5})(?:v\\d+)?$");

    private AcademicIdentifierUtils() {
    }

    /**
     * Normalizes a DOI string (strips https://doi.org/, doi:, trailing punctuation) or returns null if invalid.
     */
    public static String normalizeDoi(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim()
                .replaceFirst("(?i)^https?://(?:dx\\.)?doi\\.org/", "")
                .replaceFirst("(?i)^doi:\\s*", "")
                .trim();
        Matcher matcher = DOI_PATTERN.matcher(trimmed);
        if (!matcher.find()) {
            return null;
        }
        String doi = matcher.group(1);
        while (doi.endsWith(".") || doi.endsWith(",") || doi.endsWith(";") || doi.endsWith(")")) {
            if (doi.endsWith(")") && doi.contains("(")) {
                break;
            }
            doi = doi.substring(0, doi.length() - 1);
        }
        return doi.isBlank() ? null : doi.toLowerCase(Locale.ROOT);
    }

    /**
     * Checks whether the entire user query is a single DOI lookup (e.g. "10.1038/..." or "https://doi.org/10.1038/...").
     */
    public static String extractDoi(String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        String cleaned = query.trim();
        if (cleaned.contains(" ")) {
            return null;
        }
        if (cleaned.startsWith("10.")
                || cleaned.toLowerCase(Locale.ROOT).startsWith("doi:")
                || cleaned.toLowerCase(Locale.ROOT).contains("doi.org/10.")) {
            return normalizeDoi(cleaned);
        }
        return null;
    }

    /**
     * Extracts canonical versionless arXiv ID (e.g. "2312.10997") from URL, DOI, or query.
     */
    public static String extractArxivId(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.trim();
        Matcher bare = BARE_ARXIV_PATTERN.matcher(trimmed);
        if (bare.matches()) {
            return bare.group(1).toLowerCase(Locale.ROOT);
        }
        Matcher matcher = ARXIV_ID_PATTERN.matcher(trimmed);
        if (matcher.find()) {
            return matcher.group(1).toLowerCase(Locale.ROOT);
        }
        return null;
    }

    public static String arxivPdfFromUrl(String url) {
        String id = extractArxivId(url);
        return id != null ? "https://arxiv.org/pdf/" + id + ".pdf" : null;
    }

    public static String arxivPdfFromDoi(String doi) {
        String id = extractArxivId(doi);
        return id != null ? "https://arxiv.org/pdf/" + id + ".pdf" : null;
    }

    /**
     * Produces an alphanumeric lowercase fingerprint for fuzzy cross-source title deduplication.
     */
    public static String titleFingerprint(String title) {
        if (title == null || title.isBlank()) {
            return null;
        }
        String fp = title.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{IsAlphabetic}\\p{IsDigit}]+", "");
        return fp.length() >= 10 ? fp : null;
    }
}
