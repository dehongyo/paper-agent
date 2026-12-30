package com.paperagent.service;

import com.paperagent.dto.DiscoveryResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Unpaywall Open Access resolver & OA full-text search client.
 * Resolves DOIs against 50M+ legal open-access full-text PDFs across global repositories.
 */
@Slf4j
@Component
public class UnpaywallClient {

    private static final int MAX_CACHE_ENTRIES = 2048;
    private static final Duration DOI_TIMEOUT = Duration.ofSeconds(4);
    private static final Duration SEARCH_TIMEOUT = Duration.ofSeconds(8);

    private final String politeEmail;
    private final WebClient webClient;
    private final Map<String, Optional<DiscoveryResult>> doiCache = new ConcurrentHashMap<>();

    public UnpaywallClient(
            @Value("${paperagent.discovery.polite-email:paperagent@research.org}") String politeEmail
    ) {
        this.politeEmail = (politeEmail == null || politeEmail.isBlank())
                ? "paperagent@research.org"
                : politeEmail.trim();
        ExchangeStrategies strategies = ExchangeStrategies.builder()
                .codecs(cfg -> cfg.defaultCodecs().maxInMemorySize(4 * 1024 * 1024))
                .build();
        this.webClient = WebClient.builder()
                .baseUrl("https://api.unpaywall.org")
                .defaultHeader(HttpHeaders.USER_AGENT, "PaperAgent/1.0 (mailto:" + this.politeEmail + ")")
                .exchangeStrategies(strategies)
                .build();
    }

    /**
     * Resolves open-access metadata & direct PDF link for a DOI (cached in-memory).
     */
    public Optional<DiscoveryResult> resolveByDoi(String rawDoi) {
        String doi = AcademicIdentifierUtils.normalizeDoi(rawDoi);
        if (doi == null) {
            return Optional.empty();
        }
        Optional<DiscoveryResult> cached = doiCache.get(doi);
        if (cached != null) {
            return cached;
        }
        try {
            Map<?, ?> response = webClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/v2/{doi}")
                            .queryParam("email", politeEmail)
                            .build(doi))
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block(DOI_TIMEOUT);
            Optional<DiscoveryResult> parsed = Optional.ofNullable(parseDoiObject(response));
            if (doiCache.size() > MAX_CACHE_ENTRIES) {
                doiCache.clear();
            }
            doiCache.put(doi, parsed);
            return parsed;
        } catch (Exception e) {
            log.debug("Unpaywall lookup failed for DOI {}: {}", doi, e.getMessage());
            doiCache.put(doi, Optional.empty());
            return Optional.empty();
        }
    }

    /**
     * Finds the best direct Open Access PDF URL for a DOI, or null if none is available.
     */
    public String findPdfUrl(String rawDoi) {
        return resolveByDoi(rawDoi)
                .map(DiscoveryResult::pdfUrl)
                .filter(url -> !url.isBlank())
                .orElse(null);
    }

    /**
     * Searches Unpaywall Open Access works by title/keyword or direct DOI.
     */
    public List<DiscoveryResult> search(String query, int limit) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String directDoi = AcademicIdentifierUtils.extractDoi(query);
        if (directDoi != null) {
            return resolveByDoi(directDoi).map(List::of).orElse(List.of());
        }

        try {
            List<DiscoveryResult> primary = executeTitleSearch(query.trim(), limit);
            if (!primary.isEmpty()) {
                return primary;
            }
            String[] parts = query.trim().split("\\s+");
            if (parts.length >= 4) {
                String shorter = String.join(" ", java.util.Arrays.copyOfRange(parts, 0, 3));
                return executeTitleSearch(shorter, limit);
            }
            return List.of();
        } catch (Exception e) {
            log.warn("Unpaywall search failed: {}", e.getMessage());
            return List.of();
        }
    }

    private List<DiscoveryResult> executeTitleSearch(String q, int limit) {
        Map<?, ?> response = webClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/v2/search")
                        .queryParam("query", q)
                        .queryParam("is_oa", "true")
                        .queryParam("email", politeEmail)
                        .build())
                .retrieve()
                .bodyToMono(Map.class)
                .block(SEARCH_TIMEOUT);
        return parseSearchResponse(response, limit);
    }

    List<DiscoveryResult> parseSearchResponse(Map<?, ?> response, int limit) {
        if (response == null || !(response.get("results") instanceof List<?> list)) {
            return List.of();
        }
        int max = Math.max(1, Math.min(limit, 50));
        List<DiscoveryResult> results = new ArrayList<>();
        for (Object item : list) {
            if (results.size() >= max) {
                break;
            }
            if (item instanceof Map<?, ?> wrapper) {
                Object inner = wrapper.get("response") instanceof Map<?, ?> resp ? resp : wrapper;
                if (inner instanceof Map<?, ?> doiObj) {
                    DiscoveryResult parsed = parseDoiObject(doiObj);
                    if (parsed != null) {
                        results.add(parsed);
                    }
                }
            }
        }
        return results;
    }

    DiscoveryResult parseDoiObject(Map<?, ?> obj) {
        if (obj == null) {
            return null;
        }
        String doi = AcademicIdentifierUtils.normalizeDoi(str(obj.get("doi")));
        String title = cleanText(str(obj.get("title")));
        if (title == null && doi == null) {
            return null;
        }

        String year = str(obj.get("year"));
        String venue = cleanText(str(obj.get("journal_name")));
        boolean isOa = Boolean.TRUE.equals(obj.get("is_oa"));

        List<String> authors = new ArrayList<>();
        if (obj.get("z_authors") instanceof List<?> zAuthors) {
            for (Object a : zAuthors) {
                if (a instanceof Map<?, ?> am) {
                    String given = str(am.get("given"));
                    String family = str(am.get("family"));
                    String rawName = str(am.get("name"));
                    String full = family != null
                            ? (given != null ? given + " " + family : family)
                            : rawName;
                    if (full != null && !full.isBlank()) {
                        authors.add(full.trim());
                    }
                }
            }
        }

        String pdfUrl = null;
        String oaLandingUrl = null;
        if (obj.get("best_oa_location") instanceof Map<?, ?> bestOa) {
            pdfUrl = str(bestOa.get("url_for_pdf"));
            oaLandingUrl = str(bestOa.get("url"));
        }

        if (pdfUrl == null && obj.get("oa_locations") instanceof List<?> oaLocations) {
            for (Object locObj : oaLocations) {
                if (locObj instanceof Map<?, ?> loc) {
                    String candidatePdf = str(loc.get("url_for_pdf"));
                    if (candidatePdf != null) {
                        pdfUrl = candidatePdf;
                        if (oaLandingUrl == null) {
                            oaLandingUrl = str(loc.get("url"));
                        }
                        break;
                    }
                }
            }
        }

        String doiUrl = str(obj.get("doi_url"));
        String landingUrl = firstNonBlank(
                oaLandingUrl,
                doiUrl,
                doi != null ? "https://doi.org/" + doi : null
        );

        boolean hasPdf = pdfUrl != null && !pdfUrl.isBlank();
        return new DiscoveryResult(
                doi != null ? doi : (title != null ? title : "unpaywall"),
                "Unpaywall",
                title != null ? title : (doi != null ? "DOI: " + doi : "Open Access Article"),
                authors,
                year,
                null,
                landingUrl,
                pdfUrl,
                doi,
                venue,
                null,
                isOa || hasPdf,
                hasPdf ? "Unpaywall" : null,
                List.of("Unpaywall")
        );
    }

    private static String str(Object val) {
        if (val == null) return null;
        String s = val.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String cleanText(String s) {
        if (s == null) return null;
        String normalized = s.replaceAll("<[^>]+>", "").replaceAll("\\s+", " ").trim();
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
