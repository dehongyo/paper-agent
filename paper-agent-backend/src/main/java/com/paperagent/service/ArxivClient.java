package com.paperagent.service;

import com.paperagent.dto.DiscoveryResult;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class ArxivClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private static final Set<String> ARXIV_STOPWORDS = Set.of(
            "the", "of", "for", "in", "on", "and", "or", "with", "to", "a", "an", "by", "from", "based", "using", "via"
    );

    private final WebClient webClient;

    public ArxivClient() {
        ExchangeStrategies strategies = ExchangeStrategies.builder()
                .codecs(cfg -> cfg.defaultCodecs().maxInMemorySize(4 * 1024 * 1024))
                .build();
        this.webClient = WebClient.builder()
                .baseUrl("https://export.arxiv.org")
                .defaultHeader(HttpHeaders.USER_AGENT, "PaperAgent/1.0 (Academic Literature Research Assistant)")
                .exchangeStrategies(strategies)
                .build();
    }

    public List<DiscoveryResult> search(String query, int limit) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String directArxivId = AcademicIdentifierUtils.extractArxivId(query);
        int safeLimit = Math.max(1, Math.min(limit, 50));

        if (directArxivId != null && !query.trim().contains(" ")) {
            String xml = webClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/api/query")
                            .queryParam("id_list", directArxivId)
                            .build())
                    .retrieve()
                    .bodyToMono(String.class)
                    .block(TIMEOUT);
            return parse(xml);
        }

        String primaryQuery = buildArxivSearchQuery(query, true);
        List<DiscoveryResult> primaryResults = parse(executeArxivSearch(primaryQuery, safeLimit));
        if (!primaryResults.isEmpty()) {
            return primaryResults;
        }

        // Fallback: if strict AND query returned 0 results on a multi-word query, relax to relevance OR query
        String relaxedQuery = buildArxivSearchQuery(query, false);
        if (!relaxedQuery.equals(primaryQuery)) {
            return parse(executeArxivSearch(relaxedQuery, safeLimit));
        }
        return List.of();
    }

    private String executeArxivSearch(String formattedQuery, int safeLimit) {
        return webClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/api/query")
                        .queryParam("search_query", formattedQuery)
                        .queryParam("start", 0)
                        .queryParam("max_results", safeLimit)
                        .queryParam("sortBy", "relevance")
                        .queryParam("sortOrder", "descending")
                        .build())
                .retrieve()
                .bodyToMono(String.class)
                .block(TIMEOUT);
    }

    static String buildArxivSearchQuery(String rawQuery) {
        return buildArxivSearchQuery(rawQuery, true);
    }

    static String buildArxivSearchQuery(String rawQuery, boolean strictAnd) {
        String trimmed = rawQuery.trim();
        if (trimmed.contains("all:") || trimmed.contains("ti:") || trimmed.contains("au:")) {
            return trimmed;
        }
        List<String> cleanTokens = Arrays.stream(trimmed.split("\\s+"))
                .map(t -> t.replaceAll("[^A-Za-z0-9\\-+]", ""))
                .filter(t -> t.length() >= 2 && !ARXIV_STOPWORDS.contains(t.toLowerCase(Locale.ROOT)))
                .limit(strictAnd ? 4 : 6)
                .toList();
        if (cleanTokens.size() >= 2) {
            String op = strictAnd ? " AND " : " OR ";
            return cleanTokens.stream()
                    .map(t -> "all:" + t)
                    .collect(Collectors.joining(op));
        }
        if (cleanTokens.size() == 1) {
            return "all:" + cleanTokens.get(0);
        }
        return "all:" + trimmed;
    }

    List<DiscoveryResult> parse(String xml) {
        if (xml == null || xml.isBlank()) {
            return List.of();
        }
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            Document document = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            NodeList entries = document.getElementsByTagName("entry");
            List<DiscoveryResult> results = new ArrayList<>();
            for (int i = 0; i < entries.getLength(); i++) {
                Element entry = (Element) entries.item(i);
                String rawId = text(entry, "id");
                String title = normalize(text(entry, "title"));
                if (title == null || title.isBlank() || "Error".equalsIgnoreCase(title)) {
                    continue;
                }
                String summary = normalize(text(entry, "summary"));
                String published = text(entry, "published");
                List<String> authors = new ArrayList<>();
                NodeList authorNodes = entry.getElementsByTagName("author");
                for (int j = 0; j < authorNodes.getLength(); j++) {
                    String authorName = normalize(text((Element) authorNodes.item(j), "name"));
                    if (authorName != null && !authorName.isEmpty()) {
                        authors.add(authorName);
                    }
                }

                String landingUrl = normalizeHttps(rawId);
                String pdfUrl = toHttpsPdfUrl(landingUrl);

                String rawDoi = firstNonBlank(text(entry, "arxiv:doi"), text(entry, "doi"));
                String doi = AcademicIdentifierUtils.normalizeDoi(rawDoi);
                if (doi == null && landingUrl != null) {
                    String arxivId = AcademicIdentifierUtils.extractArxivId(landingUrl);
                    if (arxivId != null) {
                        doi = "10.48550/arxiv." + arxivId;
                    }
                }

                String journalRef = normalize(firstNonBlank(
                        text(entry, "arxiv:journal_ref"),
                        text(entry, "journal_ref")
                ));
                String venue = (journalRef != null && !journalRef.isBlank()) ? journalRef : "arXiv";

                results.add(new DiscoveryResult(
                        landingUrl != null ? landingUrl : rawId,
                        "arXiv",
                        title,
                        authors,
                        published != null && published.length() >= 4 ? published.substring(0, 4) : null,
                        summary,
                        landingUrl,
                        pdfUrl,
                        doi,
                        venue,
                        null,
                        true,
                        "arXiv",
                        List.of("arXiv")
                ));
            }
            return results;
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String normalizeHttps(String url) {
        if (url == null || url.isBlank()) return null;
        String trimmed = url.trim();
        if (trimmed.startsWith("http://arxiv.org/")) {
            return "https://" + trimmed.substring("http://".length());
        }
        return trimmed;
    }

    private static String toHttpsPdfUrl(String landingUrl) {
        if (landingUrl == null) return null;
        String pdf = landingUrl.replace("/abs/", "/pdf/");
        if (!pdf.endsWith(".pdf")) {
            pdf = pdf + ".pdf";
        }
        return pdf;
    }

    private static String text(Element parent, String tag) {
        NodeList nodes = parent.getElementsByTagName(tag);
        return nodes.getLength() == 0 ? null : nodes.item(0).getTextContent();
    }

    private static String normalize(String value) {
        return value == null ? null : value.replaceAll("\\s+", " ").trim();
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }
}
