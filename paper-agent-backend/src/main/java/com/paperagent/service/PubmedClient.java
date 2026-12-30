package com.paperagent.service;

import com.paperagent.dto.DiscoveryResult;
import lombok.extern.slf4j.Slf4j;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

@Slf4j
@Component
public class PubmedClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(8);

    private final WebClient webClient;

    public PubmedClient() {
        ExchangeStrategies strategies = ExchangeStrategies.builder()
                .codecs(cfg -> cfg.defaultCodecs().maxInMemorySize(6 * 1024 * 1024))
                .build();
        this.webClient = WebClient.builder()
                .baseUrl("https://eutils.ncbi.nlm.nih.gov")
                .defaultHeader(HttpHeaders.USER_AGENT, "PaperAgent/1.0 (Academic Literature Research Assistant)")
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
        try {
            int safeLimit = Math.max(1, Math.min(limit, 40));
            String directDoi = AcademicIdentifierUtils.extractDoi(query);
            String langClause = "";
            if (directDoi == null && languageFilter != null) {
                if ("zh".equalsIgnoreCase(languageFilter)) {
                    langClause = " AND chi[la]";
                } else if ("en".equalsIgnoreCase(languageFilter)) {
                    langClause = " AND eng[la]";
                }
            }
            String baseQuery = query.trim();
            String term = directDoi != null ? directDoi + "[DOI]" : baseQuery + langClause;

            List<String> orderedIds = executeEsearch(term, safeLimit);
            // If multi-word translated query was too strict for PubMed AND matching, retry with core 3 terms
            if (orderedIds.isEmpty() && directDoi == null) {
                String[] parts = baseQuery.split("\\s+");
                if (parts.length >= 4) {
                    String shorterTerm = String.join(" ", java.util.Arrays.copyOfRange(parts, 0, 3)) + langClause;
                    orderedIds = executeEsearch(shorterTerm, safeLimit);
                }
            }
            if (orderedIds.isEmpty()) {
                return List.of();
            }

            String idStr = String.join(",", orderedIds);

            // Fetch JSON summaries and XML abstracts concurrently
            CompletableFuture<Map<?, ?>> summaryFuture = CompletableFuture.supplyAsync(() ->
                    webClient.get()
                            .uri(b -> b.path("/entrez/eutils/esummary.fcgi")
                                    .queryParam("db", "pubmed")
                                    .queryParam("id", idStr)
                                    .queryParam("retmode", "json")
                                    .build())
                            .retrieve()
                            .bodyToMono(Map.class)
                            .block(TIMEOUT)
            );

            CompletableFuture<Map<String, String>> abstractsFuture = CompletableFuture.supplyAsync(() ->
                    fetchAbstractsByPmids(idStr)
            );

            Map<?, ?> summaryResult = summaryFuture.join();
            Map<String, String> abstractsByPmid = abstractsFuture.exceptionally(ex -> Map.of()).join();

            return parseSummaries(summaryResult, orderedIds, abstractsByPmid);
        } catch (Exception e) {
            log.warn("PubMed search failed: {}", e.getMessage());
            return List.of();
        }
    }

    private List<String> executeEsearch(String term, int safeLimit) {
        Map<?, ?> searchResult = webClient.get()
                .uri(b -> b.path("/entrez/eutils/esearch.fcgi")
                        .queryParam("db", "pubmed")
                        .queryParam("retmax", safeLimit)
                        .queryParam("sort", "relevance")
                        .queryParam("retmode", "json")
                        .queryParam("term", term)
                        .build())
                .retrieve()
                .bodyToMono(Map.class)
                .block(TIMEOUT);

        if (searchResult == null || !(searchResult.get("esearchresult") instanceof Map<?, ?> result)) {
            return List.of();
        }
        if (!(result.get("idlist") instanceof List<?> ids) || ids.isEmpty()) {
            return List.of();
        }
        return ids.stream().map(Object::toString).toList();
    }

    private Map<String, String> fetchAbstractsByPmids(String idStr) {
        try {
            String xml = webClient.get()
                    .uri(b -> b.path("/entrez/eutils/efetch.fcgi")
                            .queryParam("db", "pubmed")
                            .queryParam("id", idStr)
                            .queryParam("retmode", "xml")
                            .build())
                    .retrieve()
                    .bodyToMono(String.class)
                    .block(TIMEOUT);
            return parseAbstractXml(xml);
        } catch (Exception e) {
            log.debug("PubMed efetch XML abstract retrieval skipped: {}", e.getMessage());
            return Map.of();
        }
    }

    Map<String, String> parseAbstractXml(String xml) {
        if (xml == null || xml.isBlank()) {
            return Map.of();
        }
        Map<String, String> map = new HashMap<>();
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            Document doc = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));

            NodeList articles = doc.getElementsByTagName("PubmedArticle");
            for (int i = 0; i < articles.getLength(); i++) {
                Element article = (Element) articles.item(i);
                NodeList pmidNodes = article.getElementsByTagName("PMID");
                if (pmidNodes.getLength() == 0) continue;
                String pmid = pmidNodes.item(0).getTextContent().trim();

                NodeList abstractNodes = article.getElementsByTagName("AbstractText");
                if (abstractNodes.getLength() == 0) continue;
                StringBuilder sb = new StringBuilder();
                for (int j = 0; j < abstractNodes.getLength(); j++) {
                    Element absEl = (Element) abstractNodes.item(j);
                    String label = absEl.getAttribute("Label");
                    String content = absEl.getTextContent();
                    if (content == null || content.isBlank()) continue;
                    if (!sb.isEmpty()) sb.append(" ");
                    if (label != null && !label.isBlank() && !"UNLABELLED".equalsIgnoreCase(label)) {
                        sb.append(label.trim()).append(": ");
                    }
                    sb.append(content.replaceAll("\\s+", " ").trim());
                }
                if (!sb.isEmpty()) {
                    map.put(pmid, sb.toString());
                }
            }
        } catch (Exception e) {
            log.debug("Failed to parse PubMed efetch XML: {}", e.getMessage());
        }
        return map;
    }

    private List<DiscoveryResult> parseSummaries(
            Map<?, ?> result,
            List<String> orderedIds,
            Map<String, String> abstractsByPmid
    ) {
        List<DiscoveryResult> results = new ArrayList<>();
        if (result == null || !(result.get("result") instanceof Map<?, ?> root)) {
            return results;
        }
        for (String pmid : orderedIds) {
            if (!(root.get(pmid) instanceof Map<?, ?> paper)) continue;
            String id = value(paper.get("uid"));
            if (id == null) id = pmid;

            String title = cleanTitle(value(paper.get("title")));
            if (title == null) continue;

            List<String> authors = new ArrayList<>();
            if (paper.get("authors") instanceof List<?> authorList) {
                for (Object a : authorList) {
                    if (a instanceof Map<?, ?> am && am.get("name") != null) {
                        String name = am.get("name").toString().trim();
                        if (!name.isEmpty()) authors.add(name);
                    }
                }
            }

            String year = null;
            if (paper.get("pubdate") instanceof String pubdate && pubdate.length() >= 4) {
                year = pubdate.substring(0, 4);
            }

            String doi = null;
            String pmcId = null;
            if (paper.get("articleids") instanceof List<?> articleIds) {
                for (Object idObj : articleIds) {
                    if (idObj instanceof Map<?, ?> idMap) {
                        String idType = value(idMap.get("idtype"));
                        String idVal = value(idMap.get("value"));
                        if ("doi".equalsIgnoreCase(idType) && idVal != null) {
                            doi = AcademicIdentifierUtils.normalizeDoi(idVal);
                        } else if ("pmc".equalsIgnoreCase(idType) && idVal != null) {
                            pmcId = idVal.trim();
                        }
                    }
                }
            }
            if (doi == null && paper.get("elocationid") instanceof String eloc) {
                doi = AcademicIdentifierUtils.normalizeDoi(eloc);
            }

            String pdfUrl = null;
            String oaSource = null;
            if (pmcId != null && !pmcId.isBlank()) {
                String normalizedPmc = pmcId.toUpperCase().startsWith("PMC")
                        ? pmcId.toUpperCase()
                        : "PMC" + pmcId;
                pdfUrl = "https://pmc.ncbi.nlm.nih.gov/articles/" + normalizedPmc + "/pdf/";
                oaSource = "PubMed Central";
            }

            String venue = firstNonBlank(value(paper.get("fulljournalname")), value(paper.get("source")));
            String landingUrl = "https://pubmed.ncbi.nlm.nih.gov/" + id + "/";
            String abstractText = abstractsByPmid.get(id);

            results.add(new DiscoveryResult(
                    id,
                    "PubMed",
                    title,
                    authors,
                    year,
                    abstractText,
                    landingUrl,
                    pdfUrl,
                    doi,
                    venue,
                    null,
                    pdfUrl != null,
                    oaSource,
                    List.of("PubMed")
            ));
        }
        return results;
    }

    private static String cleanTitle(String raw) {
        if (raw == null) return null;
        String cleaned = raw.replaceAll("<[^>]+>", "").replaceAll("\\s+", " ").trim();
        if (cleaned.endsWith(".")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        return cleaned.isEmpty() ? null : cleaned;
    }

    private static String value(Object v) {
        if (v == null) return null;
        String s = v.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }
}
