package com.paperagent.service;

import com.paperagent.dto.DiscoveryResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
public class OpenAlexClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(8);

    private final String politeEmail;
    private final WebClient webClient;
    private final Map<String, CachedWorks> searchCache = new ConcurrentHashMap<>();

    private record CachedWorks(long expiresAtMs, List<DiscoveryResult> results) {}

    public OpenAlexClient() {
        this("paperagent@research.org");
    }

    @org.springframework.beans.factory.annotation.Autowired
    public OpenAlexClient(
            @Value("${paperagent.discovery.polite-email:paperagent@research.org}") String politeEmail
    ) {
        this.politeEmail = (politeEmail == null || politeEmail.isBlank())
                ? "paperagent@research.org"
                : politeEmail.trim();
        ExchangeStrategies strategies = ExchangeStrategies.builder()
                .codecs(cfg -> cfg.defaultCodecs().maxInMemorySize(8 * 1024 * 1024))
                .build();
        this.webClient = WebClient.builder()
                .baseUrl("https://api.openalex.org")
                .defaultHeader(HttpHeaders.USER_AGENT, "PaperAgent/1.0 (mailto:" + this.politeEmail + ")")
                .exchangeStrategies(strategies)
                .build();
    }

    public List<DiscoveryResult> search(String query, int limit) {
        return search(query, limit, null);
    }

    public List<DiscoveryResult> search(String query, int limit, String languageFilter) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String normalizedDoi = AcademicIdentifierUtils.extractDoi(query);
        if (normalizedDoi != null) {
            DiscoveryResult single = findByDoi(normalizedDoi);
            return single != null ? List.of(single) : List.of();
        }

        int perPage = Math.max(1, Math.min(limit, 50));
        String lang = (languageFilter == null || languageFilter.isBlank() || "all".equalsIgnoreCase(languageFilter))
                ? null
                : languageFilter.trim().toLowerCase(Locale.ROOT);
        String cacheKey = query.trim().toLowerCase(Locale.ROOT) + "::" + perPage + "::" + (lang != null ? lang : "any");
        CachedWorks hit = searchCache.get(cacheKey);
        if (hit != null && hit.expiresAtMs() > System.currentTimeMillis()) {
            return hit.results();
        }

        List<DiscoveryResult> results;
        try {
            Map<?, ?> response = webClient.get()
                    .uri(uriBuilder -> {
                        var b = uriBuilder
                                .path("/works")
                                .queryParam("search", query.trim())
                                .queryParam("per-page", perPage)
                                .queryParam("mailto", politeEmail);
                        if (lang != null) {
                            b.queryParam("filter", "language:" + lang);
                        }
                        return b.build();
                    })
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block(TIMEOUT);
            results = parseSearchResponse(response);
        } catch (WebClientResponseException.TooManyRequests e) {
            log.debug("OpenAlex fulltext search rate-limited (429), falling back to title.search filter for '{}'", query);
            results = fallbackTitleFilterSearch(query.trim(), perPage, lang);
        }

        if (!results.isEmpty()) {
            if (searchCache.size() > 512) searchCache.clear();
            searchCache.put(cacheKey, new CachedWorks(System.currentTimeMillis() + 300_000L, results));
        }
        return results;
    }

    private List<DiscoveryResult> fallbackTitleFilterSearch(String query, int perPage, String lang) {
        try {
            String sanitized = query.replace(",", " ").replace(":", " ").replaceAll("\\s+", " ").trim();
            String filterExpr = "title.search:" + sanitized + (lang != null ? ",language:" + lang : "");
            Map<?, ?> response = webClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/works")
                            .queryParam("filter", filterExpr)
                            .queryParam("per-page", perPage)
                            .queryParam("mailto", politeEmail)
                            .build())
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block(TIMEOUT);
            return parseSearchResponse(response);
        } catch (Exception ex) {
            log.debug("OpenAlex title.search fallback failed: {}", ex.getMessage());
            return List.of();
        }
    }

    public DiscoveryResult findByDoi(String rawDoi) {
        String doi = AcademicIdentifierUtils.normalizeDoi(rawDoi);
        if (doi == null) {
            return null;
        }
        try {
            Map<?, ?> work = webClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/works/https://doi.org/" + doi)
                            .queryParam("mailto", politeEmail)
                            .build())
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block(Duration.ofSeconds(5));
            return parseWork(work);
        } catch (Exception e) {
            log.debug("OpenAlex DOI lookup missed for {}: {}", doi, e.getMessage());
            return null;
        }
    }

    public String findPdfUrlByDoi(String rawDoi) {
        DiscoveryResult work = findByDoi(rawDoi);
        return work != null ? work.pdfUrl() : null;
    }

    List<DiscoveryResult> parseSearchResponse(Map<?, ?> response) {
        if (response == null || !(response.get("results") instanceof List<?> list)) {
            return List.of();
        }
        List<DiscoveryResult> results = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> workMap) {
                DiscoveryResult parsed = parseWork(workMap);
                if (parsed != null) {
                    results.add(parsed);
                }
            }
        }
        return results;
    }

    DiscoveryResult parseWork(Map<?, ?> work) {
        if (work == null) {
            return null;
        }
        String title = cleanText(firstNonBlank(str(work.get("display_name")), str(work.get("title"))));
        if (title == null) {
            return null;
        }

        String id = str(work.get("id"));
        String year = str(work.get("publication_year"));
        String doi = AcademicIdentifierUtils.normalizeDoi(str(work.get("doi")));
        Integer citationCount = toInt(work.get("cited_by_count"));

        List<String> authors = new ArrayList<>();
        if (work.get("authorships") instanceof List<?> authorships) {
            for (Object item : authorships) {
                if (item instanceof Map<?, ?> authorship
                        && authorship.get("author") instanceof Map<?, ?> authorMap) {
                    String name = cleanText(str(authorMap.get("display_name")));
                    if (name != null) {
                        authors.add(name);
                    }
                }
            }
        }

        String abstractText = reconstructAbstract(work.get("abstract_inverted_index"));

        boolean isOa = false;
        String oaUrl = null;
        if (work.get("open_access") instanceof Map<?, ?> oaMap) {
            isOa = Boolean.TRUE.equals(oaMap.get("is_oa"));
            oaUrl = str(oaMap.get("oa_url"));
        }

        String bestOaPdf = null;
        String bestOaLanding = null;
        if (work.get("best_oa_location") instanceof Map<?, ?> bestOa) {
            bestOaPdf = str(bestOa.get("pdf_url"));
            bestOaLanding = str(bestOa.get("landing_page_url"));
        }

        String primaryPdf = null;
        String primaryLanding = null;
        String venue = null;
        if (work.get("primary_location") instanceof Map<?, ?> primaryLoc) {
            primaryPdf = str(primaryLoc.get("pdf_url"));
            primaryLanding = str(primaryLoc.get("landing_page_url"));
            if (primaryLoc.get("source") instanceof Map<?, ?> srcMap) {
                venue = cleanText(str(srcMap.get("display_name")));
            }
        }

        String pdfUrl = firstNonBlank(bestOaPdf, primaryPdf);
        if (pdfUrl == null && oaUrl != null && looksLikeDirectPdfUrl(oaUrl)) {
            pdfUrl = oaUrl;
        }
        // Check locations for arXiv / direct PDF fallback
        if (pdfUrl == null && work.get("locations") instanceof List<?> locations) {
            for (Object locObj : locations) {
                if (locObj instanceof Map<?, ?> loc) {
                    String locPdf = str(loc.get("pdf_url"));
                    if (locPdf != null && !locPdf.isBlank()) {
                        pdfUrl = locPdf.trim();
                        break;
                    }
                    String landing = str(loc.get("landing_page_url"));
                    String arxivPdf = AcademicIdentifierUtils.arxivPdfFromUrl(landing);
                    if (arxivPdf != null) {
                        pdfUrl = arxivPdf;
                        break;
                    }
                }
            }
        }

        if (pdfUrl == null && doi != null) {
            String arxivFromDoi = AcademicIdentifierUtils.arxivPdfFromDoi(doi);
            if (arxivFromDoi != null) {
                pdfUrl = arxivFromDoi;
            }
        }

        String landingUrl = firstNonBlank(
                primaryLanding,
                bestOaLanding,
                doi != null ? "https://doi.org/" + doi : null,
                id
        );

        boolean openAccess = isOa || (pdfUrl != null && !pdfUrl.isBlank());
        String oaSource = (pdfUrl != null && !pdfUrl.isBlank()) ? "OpenAlex" : null;

        return new DiscoveryResult(
                id != null ? id : (doi != null ? doi : title),
                "OpenAlex",
                title,
                authors,
                year,
                abstractText,
                landingUrl,
                pdfUrl,
                doi,
                venue,
                citationCount,
                openAccess,
                oaSource,
                List.of("OpenAlex")
        );
    }

    /**
     * Reconstructs plain-text abstract from OpenAlex's inverted index map: { "token": [0, 14, ...], ... }
     */
    static String reconstructAbstract(Object invertedObj) {
        if (!(invertedObj instanceof Map<?, ?> inverted) || inverted.isEmpty()) {
            return null;
        }
        TreeMap<Integer, String> ordered = new TreeMap<>();
        for (Map.Entry<?, ?> entry : inverted.entrySet()) {
            if (entry.getKey() == null || !(entry.getValue() instanceof List<?> positions)) {
                continue;
            }
            String word = entry.getKey().toString();
            for (Object posObj : positions) {
                Integer idx = toInt(posObj);
                if (idx != null && idx >= 0 && idx < 20_000) {
                    ordered.put(idx, word);
                }
            }
        }
        if (ordered.isEmpty()) {
            return null;
        }
        String joined = String.join(" ", ordered.values()).replaceAll("\\s+", " ").trim();
        return joined.isEmpty() ? null : joined;
    }

    private static boolean looksLikeDirectPdfUrl(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.endsWith(".pdf")
                || lower.contains("/pdf/")
                || lower.contains("arxiv.org/pdf/");
    }

    private static Integer toInt(Object val) {
        if (val instanceof Number n) {
            return n.intValue();
        }
        if (val != null) {
            try {
                return Integer.parseInt(val.toString().trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    private static String str(Object val) {
        if (val == null) return null;
        String s = val.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String cleanText(String s) {
        if (s == null) return null;
        String normalized = s.replaceAll("\\s+", " ").trim();
        return normalized.isEmpty() ? null : normalized;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }
}
