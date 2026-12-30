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
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Crossref REST API client (150M+ global DOI works).
 * Enters Crossref's fast "Polite Pool" via mailto User-Agent without requiring an API key,
 * providing reliable recall for both Chinese academic journals and international English literature.
 */
@Slf4j
@Component
public class CrossrefClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private final String politeEmail;
    private final WebClient webClient;
    private final Map<String, CachedResults> cache = new ConcurrentHashMap<>();

    private record CachedResults(long expiresAtMs, List<DiscoveryResult> items) {}

    public CrossrefClient() {
        this("paperagent@research.org");
    }

    @org.springframework.beans.factory.annotation.Autowired
    public CrossrefClient(
            @Value("${paperagent.discovery.polite-email:paperagent@research.org}") String politeEmail
    ) {
        this.politeEmail = (politeEmail == null || politeEmail.isBlank())
                ? "paperagent@research.org"
                : politeEmail.trim();
        ExchangeStrategies strategies = ExchangeStrategies.builder()
                .codecs(cfg -> cfg.defaultCodecs().maxInMemorySize(6 * 1024 * 1024))
                .build();
        this.webClient = WebClient.builder()
                .baseUrl("https://api.crossref.org")
                .defaultHeader(HttpHeaders.USER_AGENT, "PaperAgent/1.0 (mailto:" + this.politeEmail + ")")
                .exchangeStrategies(strategies)
                .build();
    }

    public List<DiscoveryResult> search(String query, int limit, String sourceTag) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        int rows = Math.max(1, Math.min(limit, 40));
        String tag = (sourceTag == null || sourceTag.isBlank()) ? "OpenAlex" : sourceTag;
        String cacheKey = query.trim().toLowerCase(Locale.ROOT) + "::" + rows + "::" + tag;
        CachedResults hit = cache.get(cacheKey);
        if (hit != null && hit.expiresAtMs() > System.currentTimeMillis()) {
            return hit.items();
        }

        try {
            Map<?, ?> response = webClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/works")
                            .queryParam("query", query.trim())
                            .queryParam("rows", rows)
                            .queryParam("mailto", politeEmail)
                            .build())
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block(TIMEOUT);

            List<DiscoveryResult> parsed = parseResponse(response, tag);
            if (!parsed.isEmpty()) {
                if (cache.size() > 512) cache.clear();
                cache.put(cacheKey, new CachedResults(System.currentTimeMillis() + 300_000L, parsed));
            }
            return parsed;
        } catch (Exception e) {
            log.debug("Crossref search failed for '{}': {}", query, e.getMessage());
            return List.of();
        }
    }

    List<DiscoveryResult> parseResponse(Map<?, ?> response, String sourceTag) {
        if (response == null || !(response.get("message") instanceof Map<?, ?> message)) {
            return List.of();
        }
        if (!(message.get("items") instanceof List<?> items)) {
            return List.of();
        }

        List<DiscoveryResult> results = new ArrayList<>();
        for (Object itemObj : items) {
            if (!(itemObj instanceof Map<?, ?> item)) continue;
            String title = firstListString(item.get("title"));
            title = cleanXmlAndWhitespace(title);
            if (title == null) continue;

            String doi = AcademicIdentifierUtils.normalizeDoi(str(item.get("DOI")));
            String venue = cleanXmlAndWhitespace(firstListString(item.get("container-title")));
            String abstractText = cleanJatsAbstract(str(item.get("abstract")));
            Integer citationCount = toInt(item.get("is-referenced-by-count"));
            String year = extractYear(item);

            List<String> authors = new ArrayList<>();
            if (item.get("author") instanceof List<?> authorList) {
                for (Object aObj : authorList) {
                    if (aObj instanceof Map<?, ?> am) {
                        String given = str(am.get("given"));
                        String family = str(am.get("family"));
                        String name = str(am.get("name"));
                        String full;
                        if (family != null && given != null) {
                            // If Chinese characters in family/given, concatenate without middle space
                            full = AcademicQueryTranslator.containsChinese(family + given)
                                    ? family + given
                                    : given + " " + family;
                        } else {
                            full = family != null ? family : (given != null ? given : name);
                        }
                        if (full != null && !full.isBlank()) {
                            authors.add(full.trim());
                        }
                    }
                }
            }

            String pdfUrl = null;
            if (item.get("link") instanceof List<?> links) {
                for (Object lObj : links) {
                    if (lObj instanceof Map<?, ?> linkMap) {
                        String contentType = str(linkMap.get("content-type"));
                        String linkUrl = str(linkMap.get("URL"));
                        if (linkUrl != null && contentType != null
                                && contentType.toLowerCase(Locale.ROOT).contains("pdf")) {
                            pdfUrl = linkUrl;
                            break;
                        }
                    }
                }
            }

            String landingUrl = str(item.get("URL"));
            if (landingUrl == null && doi != null) {
                landingUrl = "https://doi.org/" + doi;
            }
            if ("Semantic Scholar".equals(sourceTag) && doi != null) {
                landingUrl = "https://www.semanticscholar.org/paper/DOI:" + doi;
            }

            results.add(new DiscoveryResult(
                    doi != null ? doi : title,
                    sourceTag,
                    title,
                    authors,
                    year,
                    abstractText,
                    landingUrl,
                    pdfUrl,
                    doi,
                    venue,
                    citationCount,
                    pdfUrl != null,
                    pdfUrl != null ? sourceTag : null,
                    List.of(sourceTag)
            ));
        }
        return results;
    }

    private static String extractYear(Map<?, ?> item) {
        for (String key : List.of("published-print", "published-online", "published", "issued", "created")) {
            if (item.get(key) instanceof Map<?, ?> dateObj
                    && dateObj.get("date-parts") instanceof List<?> outer
                    && !outer.isEmpty()
                    && outer.get(0) instanceof List<?> inner
                    && !inner.isEmpty()
                    && inner.get(0) != null) {
                String y = inner.get(0).toString().trim();
                if (y.length() >= 4) {
                    return y.substring(0, 4);
                }
            }
        }
        return null;
    }

    private static String firstListString(Object val) {
        if (val instanceof List<?> list && !list.isEmpty() && list.get(0) != null) {
            return list.get(0).toString();
        }
        return val instanceof String s ? s : null;
    }

    private static String cleanJatsAbstract(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String stripped = raw
                .replaceAll("(?i)<jats:title[^>]*>.*?</jats:title>", " ")
                .replaceAll("<[^>]+>", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return stripped.isEmpty() ? null : stripped;
    }

    private static String cleanXmlAndWhitespace(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String cleaned = raw.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
        return cleaned.isEmpty() ? null : cleaned;
    }

    private static Integer toInt(Object val) {
        if (val instanceof Number n) return n.intValue();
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
}
