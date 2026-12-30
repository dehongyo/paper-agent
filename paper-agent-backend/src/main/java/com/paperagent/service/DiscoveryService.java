package com.paperagent.service;

import com.paperagent.dto.DiscoveryResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Slf4j
@Service
public class DiscoveryService {

    private static final int MAX_LIMIT = 50;
    private static final int MAX_UNPAYWALL_ENRICH = 16;
    private static final long SOURCE_TIMEOUT_MS = 9_000L;
    private static final long UNPAYWALL_ENRICH_BUDGET_MS = 3_800L;

    private final OpenAlexClient openAlexClient;
    private final SemanticScholarClient semanticScholarClient;
    private final ArxivClient arxivClient;
    private final PubmedClient pubmedClient;
    private final UnpaywallClient unpaywallClient;
    private final DblpClient dblpClient;
    private final AcademicQueryTranslator queryTranslator;
    private final CrossrefClient crossrefClient;

    private final ExecutorService discoveryExecutor = Executors.newFixedThreadPool(14, r -> {
        Thread t = new Thread(r, "paper-discovery-worker");
        t.setDaemon(true);
        return t;
    });

    public DiscoveryService(
            OpenAlexClient openAlexClient,
            SemanticScholarClient semanticScholarClient,
            ArxivClient arxivClient,
            PubmedClient pubmedClient,
            UnpaywallClient unpaywallClient,
            DblpClient dblpClient
    ) {
        this(openAlexClient, semanticScholarClient, arxivClient, pubmedClient, unpaywallClient, dblpClient,
                new AcademicQueryTranslator(), null);
    }

    public DiscoveryService(
            OpenAlexClient openAlexClient,
            SemanticScholarClient semanticScholarClient,
            ArxivClient arxivClient,
            PubmedClient pubmedClient,
            UnpaywallClient unpaywallClient,
            DblpClient dblpClient,
            AcademicQueryTranslator queryTranslator
    ) {
        this(openAlexClient, semanticScholarClient, arxivClient, pubmedClient, unpaywallClient, dblpClient,
                queryTranslator, null);
    }

    @Autowired
    public DiscoveryService(
            OpenAlexClient openAlexClient,
            SemanticScholarClient semanticScholarClient,
            ArxivClient arxivClient,
            PubmedClient pubmedClient,
            UnpaywallClient unpaywallClient,
            DblpClient dblpClient,
            AcademicQueryTranslator queryTranslator,
            CrossrefClient crossrefClient
    ) {
        this.openAlexClient = openAlexClient;
        this.semanticScholarClient = semanticScholarClient;
        this.arxivClient = arxivClient;
        this.pubmedClient = pubmedClient;
        this.unpaywallClient = unpaywallClient;
        this.dblpClient = dblpClient;
        this.queryTranslator = queryTranslator != null ? queryTranslator : new AcademicQueryTranslator();
        this.crossrefClient = crossrefClient;
    }

    /**
     * If the input query contains Chinese characters, returns the translated English academic keywords;
     * otherwise returns null.
     */
    public String resolveTranslatedQuery(String query) {
        if (query == null || query.isBlank() || !AcademicQueryTranslator.containsChinese(query)) {
            return null;
        }
        String translated = queryTranslator.toEnglishQuery(query.trim());
        if (translated == null || translated.isBlank() || translated.equals(query.trim())) {
            return null;
        }
        return translated;
    }

    public List<DiscoveryResult> search(String query, String source, int limit) {
        return search(query, source, limit, "all");
    }

    public List<DiscoveryResult> search(String query, String source, int limit, String lang) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String trimmedQuery = query.trim();
        String safeSource = (source == null || source.isBlank())
                ? "all"
                : source.trim().toLowerCase(Locale.ROOT);
        String safeLang = normalizeLang(lang);
        int safeLimit = limit <= 0 ? 10 : Math.min(limit, MAX_LIMIT);

        boolean inputHasZh = AcademicQueryTranslator.containsChinese(trimmedQuery);
        boolean isDoiLookup = AcademicIdentifierUtils.extractDoi(trimmedQuery) != null;

        String englishQuery = (!isDoiLookup && !"zh".equals(safeLang) && inputHasZh)
                ? queryTranslator.toEnglishQuery(trimmedQuery)
                : trimmedQuery;
        String chineseQuery = (!isDoiLookup && "zh".equals(safeLang) && !inputHasZh)
                ? queryTranslator.toChineseQuery(trimmedQuery)
                : trimmedQuery;
        // For PubMed chi[la], MeSH / English terms + chi[la] works best because PubMed indexes translated English titles
        String pubmedZhQuery = (!isDoiLookup && inputHasZh)
                ? queryTranslator.toEnglishQuery(trimmedQuery)
                : trimmedQuery;

        List<NamedSourceTask> tasks = buildSourceTasks(
                trimmedQuery, safeSource, safeLang, safeLimit, inputHasZh, isDoiLookup,
                englishQuery, chineseQuery, pubmedZhQuery
        );

        if (tasks.isEmpty()) {
            return List.of();
        }

        // 1. Execute all selected academic engines concurrently
        List<CompletableFuture<List<DiscoveryResult>>> futures = tasks.stream()
                .map(task -> CompletableFuture.supplyAsync(() -> {
                    try {
                        List<DiscoveryResult> list = task.call().get();
                        return list != null ? list : List.<DiscoveryResult>of();
                    } catch (Exception e) {
                        log.warn("{} search failed: {}", task.name(), e.getMessage());
                        return List.<DiscoveryResult>of();
                    }
                }, discoveryExecutor).completeOnTimeout(List.of(), SOURCE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
                .toList();

        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

        // 2. Cross-source deduplication & Reciprocal Rank Fusion (RRF)
        List<MergedWork> mergedWorks = new ArrayList<>();
        Map<String, MergedWork> byDoi = new HashMap<>();
        Map<String, MergedWork> byArxivId = new HashMap<>();
        Map<String, MergedWork> byTitleFp = new HashMap<>();

        for (CompletableFuture<List<DiscoveryResult>> future : futures) {
            List<DiscoveryResult> sourceList = future.join();
            for (int rank = 0; rank < sourceList.size(); rank++) {
                DiscoveryResult item = sourceList.get(rank);
                if (item == null || item.title() == null || item.title().isBlank()) {
                    continue;
                }
                if (!matchesLanguageMode(item, safeLang, isDoiLookup)) {
                    continue;
                }

                double rrfContribution = 1.0 / (rank + 3.0);

                String normDoi = AcademicIdentifierUtils.normalizeDoi(item.doi());
                String arxivId = firstNonNull(
                        AcademicIdentifierUtils.extractArxivId(item.externalId()),
                        AcademicIdentifierUtils.extractArxivId(item.landingUrl()),
                        AcademicIdentifierUtils.extractArxivId(item.pdfUrl()),
                        AcademicIdentifierUtils.extractArxivId(normDoi)
                );
                String titleFp = AcademicIdentifierUtils.titleFingerprint(item.title());

                MergedWork existing = null;
                if (normDoi != null) existing = byDoi.get(normDoi);
                if (existing == null && arxivId != null) existing = byArxivId.get(arxivId);
                if (existing == null && titleFp != null) existing = byTitleFp.get(titleFp);

                if (existing != null) {
                    existing.merge(item, normDoi, rrfContribution);
                } else {
                    MergedWork created = new MergedWork(item, normDoi, rrfContribution, mergedWorks.size());
                    mergedWorks.add(created);
                    existing = created;
                }

                if (normDoi != null) byDoi.putIfAbsent(normDoi, existing);
                if (arxivId != null) byArxivId.putIfAbsent(arxivId, existing);
                if (titleFp != null) byTitleFp.putIfAbsent(titleFp, existing);
            }
        }

        // 3. Rank by RRF consensus score
        mergedWorks.sort(Comparator
                .comparingDouble(MergedWork::score).reversed()
                .thenComparingInt(MergedWork::insertionOrder));

        List<MergedWork> topCandidates = mergedWorks.stream()
                .limit(safeLimit)
                .toList();

        // 4. Concurrent Unpaywall Open Access PDF enrichment for papers with DOI but missing direct PDF
        if (unpaywallClient != null && !"unpaywall".equals(safeSource)) {
            enrichMissingPdfsWithUnpaywall(topCandidates);
        }

        return topCandidates.stream()
                .map(MergedWork::toDiscoveryResult)
                .toList();
    }

    private List<NamedSourceTask> buildSourceTasks(
            String trimmedQuery,
            String safeSource,
            String safeLang,
            int safeLimit,
            boolean inputHasZh,
            boolean isDoiLookup,
            String englishQuery,
            String chineseQuery,
            String pubmedZhQuery
    ) {
        List<NamedSourceTask> tasks = new ArrayList<>();

        // ── Mode 1: Chinese Literature Only (lang = "zh") ──
        if ("zh".equals(safeLang)) {
            if ("all".equals(safeSource) || "openalex".equals(safeSource)) {
                if (openAlexClient != null) {
                    tasks.add(new NamedSourceTask("OpenAlex-ZH",
                            () -> openAlexClient.search(chineseQuery, safeLimit, "zh")));
                }
                if (crossrefClient != null) {
                    tasks.add(new NamedSourceTask("Crossref-ZH",
                            () -> crossrefClient.search(chineseQuery, safeLimit, "OpenAlex")));
                }
            }
            if ("semantic-scholar".equals(safeSource)) {
                if (semanticScholarClient != null) {
                    tasks.add(new NamedSourceTask("SemanticScholar-ZH",
                            () -> semanticScholarClient.search(chineseQuery, safeLimit)));
                }
                if (crossrefClient != null) {
                    tasks.add(new NamedSourceTask("SemanticScholar-DOI-ZH",
                            () -> crossrefClient.search(chineseQuery, safeLimit, "Semantic Scholar")));
                }
                if (openAlexClient != null) {
                    tasks.add(new NamedSourceTask("SemanticScholar-OA-ZH",
                            () -> remapToSemanticScholarDoiLinks(openAlexClient.search(chineseQuery, safeLimit, "zh"))));
                }
            }
            if ("all".equals(safeSource) || "pubmed".equals(safeSource)) {
                if (pubmedClient != null) {
                    tasks.add(new NamedSourceTask("PubMed-ZH",
                            () -> pubmedClient.search(pubmedZhQuery, safeLimit, "zh")));
                }
            }
            if ("arxiv".equals(safeSource)) {
                if (arxivClient != null) {
                    tasks.add(new NamedSourceTask("arXiv-ZH",
                            () -> arxivClient.search(chineseQuery, safeLimit)));
                }
            }
            if ("unpaywall".equals(safeSource)) {
                tasks.add(new NamedSourceTask("Unpaywall-ZH",
                        () -> searchUnpaywallWithSupplement(chineseQuery, safeLimit, "zh")));
            }
            return tasks;
        }

        // ── Mode 2 & 3: English Only ("en") or Bilingual ("all") ──
        String oaLangFilter = "en".equals(safeLang) ? "en" : null;
        String pubmedLangFilter = "en".equals(safeLang) ? "en" : null;

        if ("all".equals(safeSource) || "openalex".equals(safeSource)) {
            if (openAlexClient != null) {
                tasks.add(new NamedSourceTask("OpenAlex", () -> {
                    List<DiscoveryResult> primary = oaLangFilter != null
                            ? openAlexClient.search(englishQuery, safeLimit, oaLangFilter)
                            : openAlexClient.search(englishQuery, safeLimit);
                    if (!primary.isEmpty() || crossrefClient == null) {
                        return primary;
                    }
                    return crossrefClient.search(englishQuery, safeLimit, "OpenAlex");
                }));
            }
            // In Bilingual ("all") mode with a Chinese query, ALSO recall authentic Chinese literature in parallel!
            if ("all".equals(safeLang) && inputHasZh && !isDoiLookup) {
                if (openAlexClient != null) {
                    tasks.add(new NamedSourceTask("OpenAlex-Bilingual-ZH",
                            () -> openAlexClient.search(trimmedQuery, Math.max(8, safeLimit / 2), "zh")));
                }
                if (crossrefClient != null) {
                    tasks.add(new NamedSourceTask("Crossref-Bilingual-ZH",
                            () -> crossrefClient.search(trimmedQuery, Math.max(8, safeLimit / 2), "OpenAlex")));
                }
            }
        }

        if ("all".equals(safeSource) || "arxiv".equals(safeSource)) {
            if (arxivClient != null) {
                tasks.add(new NamedSourceTask("arXiv", () -> arxivClient.search(englishQuery, safeLimit)));
            }
        }

        if ("all".equals(safeSource) || "semantic-scholar".equals(safeSource)) {
            if (semanticScholarClient != null) {
                tasks.add(new NamedSourceTask("Semantic Scholar", () -> {
                    List<DiscoveryResult> s2Hits = semanticScholarClient.search(englishQuery, safeLimit);
                    if (!"semantic-scholar".equals(safeSource)) {
                        return s2Hits;
                    }
                    // When viewing the dedicated Semantic Scholar tab, hydrate autocomplete items & top up via DOI graph
                    return hydrateAndSupplementSemanticScholar(s2Hits, englishQuery, safeLimit, oaLangFilter);
                }));
            }
        }

        if ("all".equals(safeSource) || "pubmed".equals(safeSource)) {
            if (pubmedClient != null) {
                tasks.add(new NamedSourceTask("PubMed", () -> pubmedLangFilter != null
                        ? pubmedClient.search(englishQuery, safeLimit, pubmedLangFilter)
                        : pubmedClient.search(englishQuery, safeLimit)));
            }
        }

        if ("unpaywall".equals(safeSource) || ("all".equals(safeSource) && isDoiLookup)) {
            if (unpaywallClient != null) {
                tasks.add(new NamedSourceTask("Unpaywall", () ->
                        "unpaywall".equals(safeSource)
                                ? searchUnpaywallWithSupplement(englishQuery, safeLimit, oaLangFilter)
                                : unpaywallClient.search(englishQuery, safeLimit)
                ));
            }
        }

        if ("dblp".equals(safeSource) && dblpClient != null) {
            tasks.add(new NamedSourceTask("DBLP", () -> dblpClient.search(englishQuery, safeLimit)));
        }

        return tasks;
    }

    /**
     * Hydrates Semantic Scholar autocomplete results (which lack full abstracts/DOIs when S2 /paper/search
     * is 429-throttled) using OpenAlex + Crossref metadata, and supplements up to safeLimit via DOI->S2 links.
     */
    private List<DiscoveryResult> hydrateAndSupplementSemanticScholar(
            List<DiscoveryResult> s2Hits,
            String englishQuery,
            int safeLimit,
            String langFilter
    ) {
        boolean needsHydration = s2Hits.size() < safeLimit
                || s2Hits.stream().anyMatch(item -> item.abstractText() == null || item.doi() == null);
        if (!needsHydration || (openAlexClient == null && crossrefClient == null)) {
            return s2Hits;
        }

        CompletableFuture<List<DiscoveryResult>> oaFuture = openAlexClient != null
                ? CompletableFuture.supplyAsync(() -> langFilter != null
                ? openAlexClient.search(englishQuery, safeLimit, langFilter)
                : openAlexClient.search(englishQuery, safeLimit), discoveryExecutor)
                : CompletableFuture.completedFuture(List.of());

        CompletableFuture<List<DiscoveryResult>> crFuture = crossrefClient != null
                ? CompletableFuture.supplyAsync(() -> crossrefClient.search(englishQuery, safeLimit, "Semantic Scholar"), discoveryExecutor)
                : CompletableFuture.completedFuture(List.of());

        List<DiscoveryResult> referencePool = new ArrayList<>();
        referencePool.addAll(oaFuture.exceptionally(e -> List.of()).join());
        referencePool.addAll(crFuture.exceptionally(e -> List.of()).join());

        Map<String, DiscoveryResult> refByTitleFp = new HashMap<>();
        for (DiscoveryResult ref : referencePool) {
            String fp = AcademicIdentifierUtils.titleFingerprint(ref.title());
            if (fp != null) {
                refByTitleFp.putIfAbsent(fp, ref);
            }
        }

        List<DiscoveryResult> enriched = new ArrayList<>();
        Set<String> seenFp = new LinkedHashSet<>();

        for (DiscoveryResult item : s2Hits) {
            String fp = AcademicIdentifierUtils.titleFingerprint(item.title());
            if (fp != null) seenFp.add(fp);
            DiscoveryResult ref = fp != null ? refByTitleFp.get(fp) : null;
            if (ref != null) {
                enriched.add(new DiscoveryResult(
                        item.externalId(),
                        "Semantic Scholar",
                        item.title(),
                        item.authors().size() >= ref.authors().size() ? item.authors() : ref.authors(),
                        item.year() != null ? item.year() : ref.year(),
                        item.abstractText() != null ? item.abstractText() : ref.abstractText(),
                        item.landingUrl(),
                        item.pdfUrl() != null ? item.pdfUrl() : ref.pdfUrl(),
                        item.doi() != null ? item.doi() : ref.doi(),
                        item.venue() != null ? item.venue() : ref.venue(),
                        item.citationCount() != null ? item.citationCount() : ref.citationCount(),
                        Boolean.TRUE.equals(item.openAccess()) || Boolean.TRUE.equals(ref.openAccess()) || ref.pdfUrl() != null,
                        item.oaSource() != null ? item.oaSource() : ref.oaSource(),
                        List.of("Semantic Scholar")
                ));
            } else {
                enriched.add(item);
            }
        }

        // Supplement remaining slots with DOI-verified works pointing to Semantic Scholar's canonical DOI paper page
        for (DiscoveryResult ref : referencePool) {
            if (enriched.size() >= safeLimit) break;
            if (ref.doi() == null) continue;
            String fp = AcademicIdentifierUtils.titleFingerprint(ref.title());
            if (fp != null && !seenFp.add(fp)) continue;

            enriched.add(new DiscoveryResult(
                    "DOI:" + ref.doi(),
                    "Semantic Scholar",
                    ref.title(),
                    ref.authors(),
                    ref.year(),
                    ref.abstractText(),
                    "https://www.semanticscholar.org/paper/DOI:" + ref.doi(),
                    ref.pdfUrl(),
                    ref.doi(),
                    ref.venue(),
                    ref.citationCount(),
                    ref.openAccess(),
                    ref.oaSource(),
                    List.of("Semantic Scholar")
            ));
        }

        return enriched;
    }

    private static List<DiscoveryResult> remapToSemanticScholarDoiLinks(List<DiscoveryResult> items) {
        if (items == null || items.isEmpty()) return List.of();
        List<DiscoveryResult> mapped = new ArrayList<>();
        for (DiscoveryResult item : items) {
            if (item.doi() == null) continue;
            mapped.add(new DiscoveryResult(
                    "DOI:" + item.doi(),
                    "Semantic Scholar",
                    item.title(),
                    item.authors(),
                    item.year(),
                    item.abstractText(),
                    "https://www.semanticscholar.org/paper/DOI:" + item.doi(),
                    item.pdfUrl(),
                    item.doi(),
                    item.venue(),
                    item.citationCount(),
                    item.openAccess(),
                    item.oaSource(),
                    List.of("Semantic Scholar")
            ));
        }
        return mapped;
    }

    private List<DiscoveryResult> searchUnpaywallWithSupplement(String targetQuery, int safeLimit, String langFilter) {
        if (unpaywallClient == null) return List.of();
        List<DiscoveryResult> direct = !"zh".equals(langFilter)
                ? unpaywallClient.search(targetQuery, safeLimit)
                : List.of();
        if (direct.size() >= Math.min(6, safeLimit)) {
            return direct;
        }

        List<DiscoveryResult> supplemented = new ArrayList<>(direct);
        List<DiscoveryResult> candidates = new ArrayList<>();
        if (openAlexClient != null) {
            candidates.addAll(openAlexClient.search(targetQuery, Math.min(safeLimit * 2, 30), langFilter));
        }
        if (candidates.isEmpty() && crossrefClient != null) {
            candidates.addAll(crossrefClient.search(targetQuery, Math.min(safeLimit * 2, 30), "Unpaywall"));
        }

        for (DiscoveryResult cand : candidates) {
            if (supplemented.size() >= safeLimit) break;
            if (cand.doi() == null) continue;
            unpaywallClient.resolveByDoi(cand.doi()).ifPresent(uw -> {
                String pdf = blankToNull(uw.pdfUrl()) != null ? uw.pdfUrl() : blankToNull(cand.pdfUrl());
                if (pdf != null || Boolean.TRUE.equals(uw.openAccess())) {
                    supplemented.add(new DiscoveryResult(
                            uw.externalId(),
                            "Unpaywall",
                            cand.title() != null ? cand.title() : uw.title(),
                            !cand.authors().isEmpty() ? cand.authors() : uw.authors(),
                            cand.year() != null ? cand.year() : uw.year(),
                            cand.abstractText(),
                            uw.landingUrl() != null ? uw.landingUrl() : cand.landingUrl(),
                            pdf,
                            cand.doi(),
                            cand.venue() != null ? cand.venue() : uw.venue(),
                            cand.citationCount(),
                            true,
                            "Unpaywall",
                            List.of("Unpaywall")
                    ));
                }
            });
        }
        return supplemented;
    }

    private static boolean matchesLanguageMode(DiscoveryResult item, String safeLang, boolean isDoiLookup) {
        if (isDoiLookup || "all".equals(safeLang)) {
            return true;
        }
        boolean hasZhText = AcademicQueryTranslator.containsChinese(item.title())
                || AcademicQueryTranslator.containsChinese(item.venue())
                || AcademicQueryTranslator.containsChinese(item.abstractText());
        if ("zh".equals(safeLang)) {
            // PubMed stores Chinese-language articles (filtered by chi[la]) with bracketed English title "[...]"
            boolean isPubmedChineseArticle = "PubMed".equalsIgnoreCase(item.source())
                    && item.title() != null
                    && item.title().startsWith("[");
            return hasZhText || isPubmedChineseArticle;
        }
        if ("en".equals(safeLang)) {
            return !AcademicQueryTranslator.containsChinese(item.title());
        }
        return true;
    }

    private static String normalizeLang(String lang) {
        if (lang == null || lang.isBlank()) return "all";
        String lower = lang.trim().toLowerCase(Locale.ROOT);
        if ("zh".equals(lower) || "en".equals(lower)) return lower;
        return "all";
    }

    private void enrichMissingPdfsWithUnpaywall(List<MergedWork> candidates) {
        List<MergedWork> needOaLookup = candidates.stream()
                .filter(w -> (w.pdfUrl == null || w.pdfUrl.isBlank())
                        && w.doi != null
                        && !w.doi.startsWith("10.48550/arxiv."))
                .limit(MAX_UNPAYWALL_ENRICH)
                .toList();

        if (needOaLookup.isEmpty()) {
            return;
        }

        List<CompletableFuture<Void>> enrichFutures = needOaLookup.stream()
                .map(work -> CompletableFuture.runAsync(() -> {
                    try {
                        Optional<DiscoveryResult> resolved = unpaywallClient.resolveByDoi(work.doi);
                        resolved.ifPresent(work::applyUnpaywallResolution);
                    } catch (Exception e) {
                        log.debug("Unpaywall enrichment skipped for {}: {}", work.doi, e.getMessage());
                    }
                }, discoveryExecutor))
                .toList();

        try {
            CompletableFuture.allOf(enrichFutures.toArray(new CompletableFuture[0]))
                    .get(UNPAYWALL_ENRICH_BUDGET_MS, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
            // Best-effort budget
        }
    }

    private record NamedSourceTask(String name, Supplier<List<DiscoveryResult>> call) {}

    private static final class MergedWork {
        private final String externalId;
        private final String primarySource;
        private final String title;
        private List<String> authors;
        private String year;
        private String abstractText;
        private String landingUrl;
        private String pdfUrl;
        private String doi;
        private String venue;
        private Integer citationCount;
        private boolean openAccess;
        private String oaSource;
        private final Set<String> matchedSources = new LinkedHashSet<>();
        private double rrfScore;
        private final int insertionOrder;

        MergedWork(DiscoveryResult initial, String normalizedDoi, double rrfContribution, int insertionOrder) {
            this.externalId = initial.externalId();
            this.primarySource = initial.source();
            this.title = initial.title();
            this.authors = initial.authors() != null ? new ArrayList<>(initial.authors()) : new ArrayList<>();
            this.year = initial.year();
            this.abstractText = blankToNull(initial.abstractText());
            this.landingUrl = blankToNull(initial.landingUrl());
            this.pdfUrl = blankToNull(initial.pdfUrl());
            this.doi = normalizedDoi != null ? normalizedDoi : blankToNull(initial.doi());
            this.venue = blankToNull(initial.venue());
            this.citationCount = initial.citationCount();
            this.openAccess = Boolean.TRUE.equals(initial.openAccess()) || this.pdfUrl != null;
            this.oaSource = blankToNull(initial.oaSource());
            if (this.oaSource == null && this.pdfUrl != null) {
                this.oaSource = initial.source();
            }
            if (initial.matchedSources() != null && !initial.matchedSources().isEmpty()) {
                this.matchedSources.addAll(initial.matchedSources());
            } else if (initial.source() != null && !initial.source().isBlank()) {
                this.matchedSources.add(initial.source());
            }
            this.rrfScore = rrfContribution;
            this.insertionOrder = insertionOrder;
        }

        void merge(DiscoveryResult incoming, String incomingDoi, double rrfContribution) {
            this.rrfScore += rrfContribution;
            if (incoming.source() != null && !incoming.source().isBlank()) {
                this.matchedSources.add(incoming.source());
            }
            if (incoming.matchedSources() != null) {
                this.matchedSources.addAll(incoming.matchedSources());
            }

            String inAbs = blankToNull(incoming.abstractText());
            if (inAbs != null && (this.abstractText == null || inAbs.length() > this.abstractText.length())) {
                this.abstractText = inAbs;
            }

            if (incoming.authors() != null && incoming.authors().size() > this.authors.size()) {
                this.authors = new ArrayList<>(incoming.authors());
            }

            if (this.year == null && incoming.year() != null && !incoming.year().isBlank()) {
                this.year = incoming.year();
            }

            if (incomingDoi != null) {
                if (this.doi == null || (this.doi.startsWith("10.48550/arxiv.") && !incomingDoi.startsWith("10.48550/arxiv."))) {
                    this.doi = incomingDoi;
                }
            }

            String inPdf = blankToNull(incoming.pdfUrl());
            if (inPdf != null) {
                if (this.pdfUrl == null || (inPdf.contains("arxiv.org/pdf/") && !this.pdfUrl.contains("arxiv.org/pdf/"))) {
                    this.pdfUrl = inPdf;
                    this.oaSource = blankToNull(incoming.oaSource()) != null ? incoming.oaSource() : incoming.source();
                }
            }

            if (this.landingUrl == null && blankToNull(incoming.landingUrl()) != null) {
                this.landingUrl = incoming.landingUrl().trim();
            }

            String inVenue = blankToNull(incoming.venue());
            if (inVenue != null && (this.venue == null || "arXiv".equalsIgnoreCase(this.venue))) {
                this.venue = inVenue;
            }

            if (incoming.citationCount() != null) {
                if (this.citationCount == null || incoming.citationCount() > this.citationCount) {
                    this.citationCount = incoming.citationCount();
                }
            }

            this.openAccess = this.openAccess || Boolean.TRUE.equals(incoming.openAccess()) || this.pdfUrl != null;
        }

        synchronized void applyUnpaywallResolution(DiscoveryResult uw) {
            if (uw == null) return;
            String uwPdf = blankToNull(uw.pdfUrl());
            if (uwPdf != null && this.pdfUrl == null) {
                this.pdfUrl = uwPdf;
                this.openAccess = true;
                this.oaSource = "Unpaywall";
                this.matchedSources.add("Unpaywall");
            } else if (Boolean.TRUE.equals(uw.openAccess())) {
                this.openAccess = true;
            }
            if (this.venue == null && blankToNull(uw.venue()) != null) {
                this.venue = uw.venue().trim();
            }
            if (this.year == null && blankToNull(uw.year()) != null) {
                this.year = uw.year().trim();
            }
            if (this.landingUrl == null && blankToNull(uw.landingUrl()) != null) {
                this.landingUrl = uw.landingUrl().trim();
            }
        }

        double score() {
            return rrfScore;
        }

        int insertionOrder() {
            return insertionOrder;
        }

        DiscoveryResult toDiscoveryResult() {
            return new DiscoveryResult(
                    externalId,
                    primarySource,
                    title,
                    List.copyOf(authors),
                    year,
                    abstractText,
                    landingUrl,
                    pdfUrl,
                    doi,
                    venue,
                    citationCount,
                    openAccess,
                    oaSource,
                    List.copyOf(matchedSources)
            );
        }
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    @SafeVarargs
    private static <T> T firstNonNull(T... items) {
        for (T item : items) {
            if (item != null) return item;
        }
        return null;
    }
}
