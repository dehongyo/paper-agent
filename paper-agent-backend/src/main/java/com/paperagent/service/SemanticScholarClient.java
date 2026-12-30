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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Component
public class SemanticScholarClient {

    private static final String FIELDS =
            "title,authors,year,abstract,url,externalIds,openAccessPdf,venue,citationCount,isOpenAccess";
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private static final Duration AUTOCOMPLETE_TIMEOUT = Duration.ofSeconds(5);
    private static final Pattern YEAR_PATTERN = Pattern.compile("\\b(19\\d{2}|20\\d{2})\\b");
    private static final Set<String> STOPWORDS = Set.of(
            "the", "of", "for", "in", "on", "and", "or", "with", "to", "a", "an", "by", "from", "based", "using"
    );

    private final WebClient webClient;
    private final Map<String, CachedSearch> shortCache = new ConcurrentHashMap<>();

    private record CachedSearch(long expiresAtMs, List<DiscoveryResult> results) {}

    public SemanticScholarClient() {
        this(null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SemanticScholarClient(
            @Value("${S2_API_KEY:${paperagent.discovery.s2-api-key:}}") String apiKey
    ) {
        ExchangeStrategies strategies = ExchangeStrategies.builder()
                .codecs(cfg -> cfg.defaultCodecs().maxInMemorySize(4 * 1024 * 1024))
                .build();
        WebClient.Builder builder = WebClient.builder()
                .baseUrl("https://api.semanticscholar.org")
                .defaultHeader(HttpHeaders.USER_AGENT, "PaperAgent/1.0 (Academic Literature Research Assistant)")
                .exchangeStrategies(strategies);
        if (apiKey != null && !apiKey.isBlank()) {
            builder.defaultHeader("x-api-key", apiKey.trim());
        }
        this.webClient = builder.build();
    }

    public List<DiscoveryResult> search(String query, int limit) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String directDoi = AcademicIdentifierUtils.extractDoi(query);
        if (directDoi != null) {
            DiscoveryResult single = findByPaperId("DOI:" + directDoi);
            return single != null ? List.of(single) : List.of();
        }
        String directArxiv = AcademicIdentifierUtils.extractArxivId(query);
        if (directArxiv != null && !query.trim().contains(" ")) {
            DiscoveryResult single = findByPaperId("ARXIV:" + directArxiv);
            if (single != null) {
                return List.of(single);
            }
        }

        int safeLimit = Math.max(1, Math.min(limit, 50));
        String cacheKey = query.trim().toLowerCase(Locale.ROOT) + "::" + safeLimit;
        CachedSearch hit = shortCache.get(cacheKey);
        if (hit != null && hit.expiresAtMs() > System.currentTimeMillis()) {
            return hit.results();
        }

        List<DiscoveryResult> parsed = List.of();
        try {
            Map<?, ?> response = executeGraphSearch(query.trim(), safeLimit);
            parsed = parse(response);
        } catch (WebClientResponseException.TooManyRequests e) {
            log.info("Semantic Scholar /paper/search hit shared anonymous 429 rate-limit; switching to /paper/autocomplete multi-phrase recall");
            parsed = searchViaAutocomplete(query.trim(), safeLimit);
        } catch (Exception e) {
            log.debug("Semantic Scholar /paper/search failed ({}), trying /paper/autocomplete fallback", e.getMessage());
            parsed = searchViaAutocomplete(query.trim(), safeLimit);
        }

        if (!parsed.isEmpty()) {
            if (shortCache.size() > 512) shortCache.clear();
            shortCache.put(cacheKey, new CachedSearch(System.currentTimeMillis() + 300_000L, parsed));
        }
        return parsed;
    }

    private Map<?, ?> executeGraphSearch(String query, int safeLimit) {
        return webClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/graph/v1/paper/search")
                        .queryParam("query", query)
                        .queryParam("limit", safeLimit)
                        .queryParam("fields", FIELDS)
                        .build())
                .retrieve()
                .bodyToMono(Map.class)
                .block(TIMEOUT);
    }

    /**
     * Uses Semantic Scholar's official /graph/v1/paper/autocomplete endpoint (which has an independent
     * public quota bucket that stays 200 OK even when /paper/search is 429-throttled).
     * Fans out across the full query + core academic 2/3-word sub-phrases to maximize recall.
     */
    List<DiscoveryResult> searchViaAutocomplete(String query, int limit) {
        List<String> subQueries = buildAutocompleteSubQueries(query);
        if (subQueries.isEmpty()) {
            return List.of();
        }

        List<CompletableFuture<List<DiscoveryResult>>> futures = subQueries.stream()
                .map(q -> CompletableFuture.supplyAsync(() -> fetchAutocompleteOnce(q)))
                .toList();

        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

        Map<String, DiscoveryResult> deduplicated = new LinkedHashMap<>();
        for (CompletableFuture<List<DiscoveryResult>> f : futures) {
            for (DiscoveryResult item : f.join()) {
                if (item != null && item.externalId() != null) {
                    deduplicated.putIfAbsent(item.externalId(), item);
                    if (deduplicated.size() >= limit) {
                        break;
                    }
                }
            }
            if (deduplicated.size() >= limit) {
                break;
            }
        }
        return new ArrayList<>(deduplicated.values());
    }

    static List<String> buildAutocompleteSubQueries(String rawQuery) {
        String trimmed = rawQuery.trim();
        if (trimmed.isEmpty()) return List.of();

        Set<String> variants = new LinkedHashSet<>();
        variants.add(trimmed.length() > 95 ? trimmed.substring(0, 95) : trimmed);

        List<String> tokens = Arrays.stream(trimmed.split("\\s+"))
                .map(t -> t.replaceAll("[^A-Za-z0-9\\-+]", ""))
                .filter(t -> t.length() >= 2 && !STOPWORDS.contains(t.toLowerCase(Locale.ROOT)))
                .toList();

        if (tokens.size() >= 3) {
            variants.add(String.join(" ", tokens.subList(0, 3)));
            variants.add(String.join(" ", tokens.subList(tokens.size() - 3, tokens.size())));
        }
        if (tokens.size() >= 2) {
            variants.add(tokens.get(0) + " " + tokens.get(1));
            if (tokens.size() >= 4) {
                variants.add(tokens.get(1) + " " + tokens.get(2));
                variants.add(tokens.get(tokens.size() - 2) + " " + tokens.get(tokens.size() - 1));
            }
        }

        return variants.stream().limit(4).toList();
    }

    private List<DiscoveryResult> fetchAutocompleteOnce(String subQuery) {
        try {
            Map<?, ?> resp = webClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/graph/v1/paper/autocomplete")
                            .queryParam("query", subQuery)
                            .build())
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block(AUTOCOMPLETE_TIMEOUT);
            return parseAutocomplete(resp);
        } catch (Exception e) {
            log.debug("Semantic Scholar autocomplete failed for '{}': {}", subQuery, e.getMessage());
            return List.of();
        }
    }

    List<DiscoveryResult> parseAutocomplete(Map<?, ?> response) {
        if (response == null || !(response.get("matches") instanceof List<?> matches)) {
            return List.of();
        }
        List<DiscoveryResult> results = new ArrayList<>();
        for (Object mObj : matches) {
            if (!(mObj instanceof Map<?, ?> match)) continue;
            String id = value(match.get("id"));
            String title = value(match.get("title"));
            if (id == null || title == null || title.length() < 8) continue;

            String authorsYear = value(match.get("authorsYear"));
            String year = null;
            List<String> authors = new ArrayList<>();
            if (authorsYear != null) {
                Matcher ym = YEAR_PATTERN.matcher(authorsYear);
                if (ym.find()) {
                    year = ym.group(1);
                }
                String authorPart = authorsYear
                        .replaceAll(",?\\s*(19\\d{2}|20\\d{2})\\b", "")
                        .replace("et al.", "")
                        .trim();
                if (!authorPart.isEmpty()) {
                    authors.add(authorPart);
                }
            }

            String landingUrl = "https://www.semanticscholar.org/paper/" + id;
            results.add(new DiscoveryResult(
                    id,
                    "Semantic Scholar",
                    title,
                    authors,
                    year,
                    null,
                    landingUrl,
                    null,
                    null,
                    null,
                    null,
                    false,
                    null,
                    List.of("Semantic Scholar")
            ));
        }
        return results;
    }

    private DiscoveryResult findByPaperId(String identifier) {
        try {
            Map<?, ?> paper = webClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/graph/v1/paper/{id}")
                            .queryParam("fields", FIELDS)
                            .build(identifier))
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block(Duration.ofSeconds(5));
            return parseSinglePaper(paper);
        } catch (Exception e) {
            log.debug("Semantic Scholar paper lookup missed for {}: {}", identifier, e.getMessage());
            return null;
        }
    }

    List<DiscoveryResult> parse(Map<?, ?> response) {
        if (response == null || !(response.get("data") instanceof List<?> data)) {
            return List.of();
        }
        List<DiscoveryResult> results = new ArrayList<>();
        for (Object item : data) {
            if (item instanceof Map<?, ?> paper) {
                DiscoveryResult parsed = parseSinglePaper(paper);
                if (parsed != null) {
                    results.add(parsed);
                }
            }
        }
        return results;
    }

    private DiscoveryResult parseSinglePaper(Map<?, ?> paper) {
        if (paper == null) {
            return null;
        }
        String title = value(paper.get("title"));
        if (title == null || title.isBlank()) {
            return null;
        }

        List<String> authors = new ArrayList<>();
        if (paper.get("authors") instanceof List<?> authorList) {
            for (Object author : authorList) {
                if (author instanceof Map<?, ?> authorMap && authorMap.get("name") != null) {
                    String name = authorMap.get("name").toString().trim();
                    if (!name.isEmpty()) {
                        authors.add(name);
                    }
                }
            }
        }

        String doi = null;
        String arxivId = null;
        String pmcId = null;
        if (paper.get("externalIds") instanceof Map<?, ?> externalIds) {
            if (externalIds.get("DOI") != null) {
                doi = AcademicIdentifierUtils.normalizeDoi(externalIds.get("DOI").toString());
            }
            if (externalIds.get("ArXiv") != null) {
                arxivId = externalIds.get("ArXiv").toString().trim();
            }
            if (externalIds.get("PubMedCentral") != null) {
                pmcId = externalIds.get("PubMedCentral").toString().trim();
            }
        }

        String pdfUrl = null;
        String oaSource = null;
        if (paper.get("openAccessPdf") instanceof Map<?, ?> pdf && pdf.get("url") != null) {
            String rawPdf = pdf.get("url").toString().trim();
            if (!rawPdf.isEmpty()) {
                pdfUrl = rawPdf;
                oaSource = "Semantic Scholar";
            }
        }
        if (pdfUrl == null && arxivId != null && !arxivId.isEmpty()) {
            pdfUrl = "https://arxiv.org/pdf/" + arxivId + ".pdf";
            oaSource = "arXiv";
        }
        if (pdfUrl == null && pmcId != null && !pmcId.isEmpty()) {
            String normalizedPmc = pmcId.toUpperCase(Locale.ROOT).startsWith("PMC")
                    ? pmcId.toUpperCase(Locale.ROOT)
                    : "PMC" + pmcId;
            pdfUrl = "https://pmc.ncbi.nlm.nih.gov/articles/" + normalizedPmc + "/pdf/";
            oaSource = "PubMed Central";
        }

        String venue = value(paper.get("venue"));
        if (venue != null && venue.isBlank()) {
            venue = null;
        }
        if (venue == null && arxivId != null && !arxivId.isEmpty()) {
            venue = "arXiv";
        }

        Integer citationCount = null;
        if (paper.get("citationCount") instanceof Number n) {
            citationCount = n.intValue();
        }

        boolean isOpenAccess = Boolean.TRUE.equals(paper.get("isOpenAccess"))
                || (pdfUrl != null && !pdfUrl.isBlank());

        String landingUrl = value(paper.get("url"));
        if ((landingUrl == null || landingUrl.isBlank()) && doi != null) {
            landingUrl = "https://doi.org/" + doi;
        }

        return new DiscoveryResult(
                value(paper.get("paperId")),
                "Semantic Scholar",
                title.trim(),
                authors,
                value(paper.get("year")),
                value(paper.get("abstract")),
                landingUrl,
                pdfUrl,
                doi,
                venue,
                citationCount,
                isOpenAccess,
                oaSource,
                List.of("Semantic Scholar")
        );
    }

    private static String value(Object value) {
        if (value == null) return null;
        String s = value.toString().trim();
        return s.isEmpty() ? null : s;
    }
}
