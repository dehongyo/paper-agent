package com.paperagent.service;

import com.paperagent.dto.DiscoveryResult;
import com.paperagent.dto.PaperImportRequest;
import com.paperagent.dto.PaperUpdateRequest;
import com.paperagent.entity.Paper;
import com.paperagent.entity.Paper.PaperStatus;
import com.paperagent.repository.PaperRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
public class PaperService {

    private final PaperRepository paperRepository;
    private final PdfParserService pdfParserService;
    private final EmbeddingService embeddingService;
    private final ChatService chatService;
    private final UnpaywallClient unpaywallClient;
    private final OpenAlexClient openAlexClient;

    private final Path uploadBasePath;
    private final HttpClient downloadHttpClient = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(12))
            .build();

    private static final int MIN_AUTO_TAGS = 3;
    private static final int MAX_AUTO_TAGS = 4;
    private static final List<String> ACADEMIC_PHRASES = List.of(
            "retrieval augmented generation",
            "graph neural networks",
            "large language models",
            "natural language processing",
            "machine learning",
            "deep learning",
            "reinforcement learning",
            "computer vision",
            "information retrieval",
            "knowledge graph",
            "question answering",
            "semantic search",
            "transformer",
            "attention mechanism",
            "citation analysis"
    );
    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "and", "are", "as", "at", "be", "been", "being", "by", "can", "for", "from",
            "has", "have", "in", "into", "is", "it", "its", "may", "of", "on", "or", "our", "that",
            "the", "their", "this", "to", "using", "via", "was", "we", "were", "with", "within",
            "paper", "study", "studies", "method", "methods", "model", "models", "result", "results",
            "approach", "proposed", "based", "show", "shows", "used"
    );

    public PaperService(
            PaperRepository paperRepository,
            PdfParserService pdfParserService,
            EmbeddingService embeddingService,
            ChatService chatService
    ) {
        this(paperRepository, pdfParserService, embeddingService, chatService, null, null);
    }

    @Autowired
    public PaperService(
            PaperRepository paperRepository,
            PdfParserService pdfParserService,
            EmbeddingService embeddingService,
            ChatService chatService,
            UnpaywallClient unpaywallClient,
            OpenAlexClient openAlexClient
    ) {
        this.paperRepository = paperRepository;
        this.pdfParserService = pdfParserService;
        this.embeddingService = embeddingService;
        this.chatService = chatService;
        this.unpaywallClient = unpaywallClient;
        this.openAlexClient = openAlexClient;

        // Resolve upload directory to absolute path based on user.dir
        String userDir = System.getProperty("user.dir");
        Path resolved = Paths.get(userDir, "uploads", "papers").toAbsolutePath().normalize();
        // Also check if there's a paper-agent-backend subdirectory with uploads
        Path backendPath = Paths.get(userDir, "paper-agent-backend", "uploads", "papers").toAbsolutePath().normalize();
        if (Files.exists(backendPath)) {
            this.uploadBasePath = backendPath;
        } else if (Files.exists(resolved)) {
            this.uploadBasePath = resolved;
        } else {
            // Default: use the resolved path from user.dir; will be created on first upload
            this.uploadBasePath = resolved;
        }
        log.info("Upload base path resolved to: {}", this.uploadBasePath);
    }

    /**
     * 上传并处理论文：保存文件 → 解析文本 → 分块 → 向量化 → 生成摘要
     */
    @Transactional
    public Paper uploadAndProcess(MultipartFile file) throws IOException {
        // 1. 保存文件
        Path uploadPath = uploadBasePath;
        Files.createDirectories(uploadPath);
        String storedFilename = UUID.randomUUID() + "_" + file.getOriginalFilename();
        Path filePath = uploadPath.resolve(storedFilename);
        file.transferTo(filePath);

        // 2. 创建 Paper 记录
        Paper paper = Paper.builder()
                .title(pdfParserService.extractTitle(filePath.toString()))
                .filename(file.getOriginalFilename())
                .filePath(filePath.toString())
                .pageCount(pdfParserService.getPageCount(filePath.toString()))
                .status(PaperStatus.UPLOADED)
                .build();
        paper = paperRepository.save(paper);

        // 3. 处理
        try {
            processPaper(paper);
        } catch (Exception e) {
            log.error("Failed to process paper {}: {}", paper.getId(), e.getMessage(), e);
            paper.setStatus(PaperStatus.ERROR);
            paperRepository.save(paper);
        }

        return paper;
    }

    /**
     * 处理论文：解析 → 分块 → 向量化 → 摘要
     */
    private void processPaper(Paper paper) throws IOException {
        Long paperId = paper.getId();

        // Parse
        paper.setStatus(PaperStatus.PARSING);
        paperRepository.save(paper);

        String fullText = pdfParserService.extractFullText(paper.getFilePath());
        List<String> chunks = pdfParserService.chunkText(fullText);
        log.info("Paper {} parsed: {} chars, {} chunks", paperId, fullText.length(), chunks.size());

        // Embed
        paper.setStatus(PaperStatus.EMBEDDING);
        paperRepository.save(paper);

        embeddingService.embedAndStore(paperId, chunks);

        // Summarize
        String summary = chatService.generateSummary(fullText);
        paper.setSummary(summary);
        autoTag(paper, fullText);
        paper.setStatus(PaperStatus.READY);
        paperRepository.save(paper);

        log.info("Paper {} processing complete", paperId);
    }

    private void autoTag(Paper paper, String fullText) {
        if (paper.getTags() != null && !paper.getTags().isBlank()) return;
        List<String> tags = generateKeywordTags(paper.getTitle(), paper.getSummary(), fullText);
        if (!tags.isEmpty()) {
            paper.setTags(serializeTags(tags));
        }
    }

    static List<String> generateKeywordTags(String title, String summary, String fullText) {
        String weightedTitle = blankToNull(title) == null ? "" : (title + " " + title + " ");
        String weightedSummary = blankToNull(summary) == null ? "" : (summary + " ");
        String body = blankToNull(fullText) == null ? "" : fullText;
        String text = (weightedTitle + weightedSummary + body).toLowerCase(Locale.ROOT);

        Map<String, Integer> scores = new LinkedHashMap<>();
        for (String phrase : ACADEMIC_PHRASES) {
            int occurrences = countOccurrences(text, phrase);
            if (occurrences > 0) {
                scores.put(phrase, occurrences * 20 + (weightedTitle.toLowerCase(Locale.ROOT).contains(phrase) ? 25 : 0));
            }
        }

        String[] terms = text.split("[^\\p{IsAlphabetic}\\p{IsDigit}]+");
        for (String term : terms) {
            if (!isUsefulKeyword(term)) {
                continue;
            }
            scores.merge(term, 1 + (weightedTitle.toLowerCase(Locale.ROOT).contains(term) ? 4 : 0), Integer::sum);
        }

        List<String> tags = new ArrayList<>();
        scores.entrySet().stream()
                .sorted(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue)
                        .reversed()
                        .thenComparing(Map.Entry::getKey))
                .map(Map.Entry::getKey)
                .filter(candidate -> tags.stream().noneMatch(existing -> overlaps(existing, candidate)))
                .limit(MAX_AUTO_TAGS)
                .forEach(tags::add);

        for (String fallback : List.of("research", "analysis", "literature")) {
            if (tags.size() >= MIN_AUTO_TAGS) {
                break;
            }
            if (!tags.contains(fallback)) {
                tags.add(fallback);
            }
        }

        return tags;
    }

    private static boolean isUsefulKeyword(String term) {
        return term.length() >= 3
                && !STOP_WORDS.contains(term)
                && !term.chars().allMatch(Character::isDigit);
    }

    private static int countOccurrences(String text, String phrase) {
        int count = 0;
        int index = text.indexOf(phrase);
        while (index >= 0) {
            count++;
            index = text.indexOf(phrase, index + phrase.length());
        }
        return count;
    }

    private static boolean overlaps(String existing, String candidate) {
        return existing.contains(candidate) || candidate.contains(existing);
    }

    /**
     * 获取所有论文（按上传时间倒序）
     */
    public List<Paper> getAllPapers() {
        return paperRepository.findAllByOrderByCreatedAtDesc();
    }

    public List<Paper> searchPapers(String query, PaperStatus status, String tag) {
        String normalizedQuery = blankToNull(query);
        String normalizedTag = blankToNull(tag);
        if (normalizedQuery == null && status == null && normalizedTag == null) {
            return paperRepository.findAllByOrderByCreatedAtDesc();
        }
        return paperRepository.search(normalizedQuery, status, normalizedTag);
    }

    public List<String> getAllTags() {
        return paperRepository.findAll().stream()
                .flatMap(paper -> parseTags(paper.getTags()).stream())
                .distinct()
                .sorted()
                .toList();
    }

    public List<Paper> getReadyPapersForWriting(List<Long> paperIds) {
        List<Paper> papers = paperIds == null || paperIds.isEmpty()
                ? paperRepository.findByStatus(PaperStatus.READY)
                : paperRepository.findByIdIn(paperIds);
        return papers.stream()
                .filter(paper -> paper.getStatus() == PaperStatus.READY)
                .toList();
    }

    /**
     * 获取单篇论文
     */
    public Paper getPaper(Long id) {
        return paperRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Paper not found: " + id));
    }

    @Transactional
    public Paper updatePaper(Long id, PaperUpdateRequest request) {
        Paper paper = getPaper(id);
        paper.setTitle(request.title().trim());
        paper.setAuthors(blankToNull(request.authors()));
        paper.setDoi(blankToNull(request.doi()));
        paper.setSourceUrl(blankToNull(request.sourceUrl()));
        paper.setPublishedAt(request.publishedAt());
        paper.setSummary(blankToNull(request.summary()));
        paper.setNotes(blankToNull(request.notes()));
        paper.setTags(serializeTags(request.tags()));
        return paperRepository.save(paper);
    }

    @Transactional
    public void deletePaper(Long id) {
        Paper paper = getPaper(id);
        embeddingService.deleteByPaperId(id);
        paperRepository.delete(paper);
        try {
            Files.deleteIfExists(Paths.get(paper.getFilePath()));
        } catch (IOException e) {
            log.warn("Failed to delete file for paper {}: {}", id, e.getMessage());
        }
    }

    public static List<String> parseTags(String tags) {
        if (tags == null || tags.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(tags.split(","))
                .map(String::trim)
                .filter(tag -> !tag.isEmpty())
                .distinct()
                .toList();
    }

    public static String serializeTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return null;
        }
        String value = tags.stream()
                .map(String::trim)
                .filter(tag -> !tag.isEmpty())
                .distinct()
                .collect(Collectors.joining(","));
        return value.isBlank() ? null : value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * Normalize direct academic URLs (arXiv abs -> HTTPS pdf, HTTP arXiv -> HTTPS).
     */
    private String normalizeDirectPdfCandidate(String urlOrDoi) {
        if (urlOrDoi == null || urlOrDoi.isBlank()) {
            return null;
        }
        String trimmed = urlOrDoi.trim();
        if (trimmed.startsWith("http://arxiv.org/")) {
            trimmed = "https://" + trimmed.substring("http://".length());
        }
        if (trimmed.contains("arxiv.org/abs/")) {
            String pdf = trimmed.replace("arxiv.org/abs/", "arxiv.org/pdf/");
            return pdf.endsWith(".pdf") ? pdf : pdf + ".pdf";
        }
        if (trimmed.contains("arxiv.org/pdf/")) {
            return trimmed.endsWith(".pdf") ? trimmed : trimmed + ".pdf";
        }
        String bareArxiv = AcademicIdentifierUtils.extractArxivId(trimmed);
        if (bareArxiv != null && !trimmed.startsWith("http")) {
            return "https://arxiv.org/pdf/" + bareArxiv + ".pdf";
        }
        return trimmed.startsWith("http://") || trimmed.startsWith("https://") ? trimmed : null;
    }

    private String extractFilenameFromUrl(String url) {
        String name = url.substring(url.lastIndexOf('/') + 1);
        int queryIdx = name.indexOf('?');
        if (queryIdx >= 0) name = name.substring(0, queryIdx);
        name = name.replaceAll("[^A-Za-z0-9._\\-]", "_");
        if (name.isBlank() || "_".equals(name)) {
            name = "paper";
        }
        if (!name.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            name = name + ".pdf";
        }
        return name;
    }

    /**
     * 从 URL 或 DOI 导入论文（向后兼容入口）
     */
    @Transactional
    public Paper importFromUrl(String urlOrDoi) throws IOException {
        return importFromRequest(new PaperImportRequest(urlOrDoi));
    }

    /**
     * 从检索结果或 URL / DOI 导入论文，自动级联 Unpaywall + OpenAlex 解锁开放获取 PDF 并写入学术元数据
     */
    @Transactional
    public Paper importFromRequest(PaperImportRequest request) throws IOException {
        String rawTarget = request.safeUrlOrDoi();
        if (rawTarget.isEmpty() && (request.pdfUrl() == null || request.pdfUrl().isBlank())) {
            throw new IllegalArgumentException("URL 或 DOI 不能为空");
        }

        String resolvedDoi = AcademicIdentifierUtils.normalizeDoi(
                request.doi() != null && !request.doi().isBlank() ? request.doi() : rawTarget
        );

        Set<String> candidateUrls = new LinkedHashSet<>();
        String directPdf = normalizeDirectPdfCandidate(request.pdfUrl());
        if (directPdf != null) {
            candidateUrls.add(directPdf);
        }

        String targetAsPdf = normalizeDirectPdfCandidate(rawTarget);
        if (targetAsPdf != null && (targetAsPdf.contains(".pdf") || targetAsPdf.contains("/pdf/"))) {
            candidateUrls.add(targetAsPdf);
        }

        DiscoveryResult openAlexMeta = null;
        if (resolvedDoi != null) {
            String arxivFromDoi = AcademicIdentifierUtils.arxivPdfFromDoi(resolvedDoi);
            if (arxivFromDoi != null) {
                candidateUrls.add(arxivFromDoi);
            }
            if (unpaywallClient != null) {
                String uwPdf = unpaywallClient.findPdfUrl(resolvedDoi);
                if (uwPdf != null && !uwPdf.isBlank()) {
                    candidateUrls.add(uwPdf.trim());
                }
            }
            if (openAlexClient != null) {
                openAlexMeta = openAlexClient.findByDoi(resolvedDoi);
                if (openAlexMeta != null && openAlexMeta.pdfUrl() != null && !openAlexMeta.pdfUrl().isBlank()) {
                    candidateUrls.add(openAlexMeta.pdfUrl().trim());
                }
            }
        }

        if (targetAsPdf != null) {
            candidateUrls.add(targetAsPdf);
        }
        if (resolvedDoi != null) {
            candidateUrls.add("https://doi.org/" + resolvedDoi);
        }

        if (candidateUrls.isEmpty()) {
            throw new IllegalArgumentException("无法识别有效的 PDF 链接或 DOI: " + rawTarget);
        }

        Path uploadPath = uploadBasePath;
        Files.createDirectories(uploadPath);

        Path downloadedFile = null;
        String chosenFilename = "imported.pdf";
        String succeededUrl = null;

        for (String candidateUrl : candidateUrls) {
            String filename = extractFilenameFromUrl(candidateUrl);
            Path tempPath = uploadPath.resolve(UUID.randomUUID() + "_" + filename);
            if (tryDownloadValidPdf(candidateUrl, tempPath)) {
                downloadedFile = tempPath;
                chosenFilename = filename;
                succeededUrl = candidateUrl;
                break;
            } else {
                Files.deleteIfExists(tempPath);
            }
        }

        if (downloadedFile == null) {
            throw new IllegalArgumentException(
                    "未能获取该文献的开放获取（Open Access）直链 PDF（可能受出版商付费墙限制），请点击「原文主页」下载 PDF 后手动上传。"
            );
        }

        // Assemble richest available metadata
        String finalTitle = blankToNull(request.title());
        if (finalTitle == null && openAlexMeta != null) {
            finalTitle = blankToNull(openAlexMeta.title());
        }
        if (finalTitle == null) {
            finalTitle = pdfParserService.extractTitle(downloadedFile.toString());
        }
        if (finalTitle != null && finalTitle.length() > 490) {
            finalTitle = finalTitle.substring(0, 490);
        }

        String finalAuthors = null;
        if (request.authors() != null && !request.authors().isEmpty()) {
            finalAuthors = String.join(", ", request.authors());
        } else if (openAlexMeta != null && openAlexMeta.authors() != null && !openAlexMeta.authors().isEmpty()) {
            finalAuthors = String.join(", ", openAlexMeta.authors());
        }
        if (finalAuthors != null && finalAuthors.length() > 990) {
            finalAuthors = finalAuthors.substring(0, 990);
        }

        LocalDate publishedAt = parseYearToLocalDate(
                request.year() != null ? request.year() : (openAlexMeta != null ? openAlexMeta.year() : null)
        );

        String sourceUrl = blankToNull(request.landingUrl());
        if (sourceUrl == null && openAlexMeta != null) {
            sourceUrl = blankToNull(openAlexMeta.landingUrl());
        }
        if (sourceUrl == null) {
            sourceUrl = succeededUrl;
        }
        if (sourceUrl != null && sourceUrl.length() > 990) {
            sourceUrl = sourceUrl.substring(0, 990);
        }

        Paper paper = Paper.builder()
                .title(finalTitle != null ? finalTitle : chosenFilename)
                .authors(finalAuthors)
                .doi(resolvedDoi)
                .sourceUrl(sourceUrl)
                .publishedAt(publishedAt)
                .filename(chosenFilename)
                .filePath(downloadedFile.toString())
                .pageCount(pdfParserService.getPageCount(downloadedFile.toString()))
                .status(PaperStatus.UPLOADED)
                .build();
        paper = paperRepository.save(paper);

        try {
            processPaper(paper);
        } catch (Exception e) {
            log.error("Failed to process imported paper {}: {}", paper.getId(), e.getMessage(), e);
            paper.setStatus(PaperStatus.ERROR);
            paperRepository.save(paper);
        }

        return paper;
    }

    private boolean tryDownloadValidPdf(String url, Path targetFile) {
        try {
            HttpRequest httpReq = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(30))
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) PaperAgent/1.0 (+https://openalex.org)")
                    .header("Accept", "application/pdf,application/octet-stream;q=0.9,*/*;q=0.8")
                    .GET()
                    .build();

            HttpResponse<InputStream> resp = downloadHttpClient.send(httpReq, HttpResponse.BodyHandlers.ofInputStream());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.debug("PDF candidate returned HTTP {} for {}", resp.statusCode(), url);
                return false;
            }
            try (InputStream in = resp.body()) {
                Files.copy(in, targetFile, StandardCopyOption.REPLACE_EXISTING);
            }
            return isPdfFile(targetFile);
        } catch (Exception e) {
            log.debug("PDF candidate download failed for {}: {}", url, e.getMessage());
            return false;
        }
    }

    private static boolean isPdfFile(Path file) {
        try {
            if (!Files.exists(file) || Files.size(file) < 64) {
                return false;
            }
            byte[] header = new byte[1024];
            try (InputStream in = Files.newInputStream(file)) {
                int read = in.read(header);
                if (read < 5) return false;
                String prefix = new String(header, 0, read, StandardCharsets.ISO_8859_1);
                return prefix.contains("%PDF-");
            }
        } catch (IOException e) {
            return false;
        }
    }

    private static LocalDate parseYearToLocalDate(String yearStr) {
        if (yearStr == null || yearStr.isBlank()) return null;
        try {
            int y = Integer.parseInt(yearStr.trim().substring(0, Math.min(4, yearStr.trim().length())));
            if (y >= 1800 && y <= 2100) {
                return LocalDate.of(y, 1, 1);
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * Get paper status (for polling)
     */
    public Paper getPaperStatus(Long id) {
        return getPaper(id);
    }

    /**
     * 获取论文全文
     */
    public String getFullText(Long id) throws IOException {
        Paper paper = getPaper(id);
        return pdfParserService.extractFullText(paper.getFilePath());
    }
}
