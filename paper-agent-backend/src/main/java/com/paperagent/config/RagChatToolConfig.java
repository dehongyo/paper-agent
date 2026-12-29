package com.paperagent.config;

import com.paperagent.dto.DiscoveryResult;
import com.paperagent.dto.SearchFilters;
import com.paperagent.entity.Paper;
import com.paperagent.service.DiscoveryService;
import com.paperagent.service.EmbeddingService;
import com.paperagent.service.EvidenceSearchService;
import com.paperagent.service.PaperService;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.util.List;

@Configuration
@Profile("dev")
public class RagChatToolConfig {

    // ── searchLibrary ──

    @Bean
    public ToolCallback searchLibraryTool(EvidenceSearchService evidenceSearchService) {
        return FunctionToolCallback.<SearchLibraryInput, List<SearchLibraryOutput>>builder(
                "searchLibrary",
                input -> evidenceSearchService
                        .searchWithParentContext(input.query(), SearchFilters.of(null), input.limit())
                        .stream()
                        .map(chunk -> new SearchLibraryOutput(
                                chunk.paperId(), chunk.paperTitle(),
                                chunk.chunkIndex(), truncate(chunk.content(), 300), chunk.similarity()))
                        .toList())
                .description("""
                        Search the local paper library for evidence related to a query.
                        Returns ranked chunks with paper IDs, titles, and content snippets.
                        Use this when the user asks about paper content, methods, results, or comparisons.
                        Do NOT call this for simple greetings or meta-questions about the library itself.
                        limit should be 3-8 depending on how many results you need.""")
                .inputType(SearchLibraryInput.class)
                .build();
    }

    // ── getPaperInfo ──

    @Bean
    public ToolCallback getPaperInfoTool(ObjectProvider<PaperService> paperServiceProvider) {
        return FunctionToolCallback.<GetPaperInfoInput, PaperInfoOutput>builder(
                "getPaperInfo",
                input -> {
                    Paper p = paperServiceProvider.getObject().getPaper(input.paperId());
                    return new PaperInfoOutput(
                            p.getId(), p.getTitle(),
                            p.getAuthors() != null ? p.getAuthors() : "Unknown",
                            p.getPublishedAt() != null ? p.getPublishedAt().toString() : null,
                            p.getSummary(), PaperService.parseTags(p.getTags()),
                            p.getDoi(), p.getStatus().name());
                })
                .description("""
                        Get detailed metadata for a specific paper by its ID.
                        Returns title, authors, publication date, summary, tags, DOI, and processing status.
                        Use this to get background on a paper before searching its content.""")
                .inputType(GetPaperInfoInput.class)
                .build();
    }

    // ── getPaperChunks ──

    @Bean
    public ToolCallback getPaperChunksTool(EmbeddingService embeddingService) {
        return FunctionToolCallback.<GetPaperChunksInput, List<PaperChunkOutput>>builder(
                "getPaperChunks",
                input -> {
                    List<String> chunks = embeddingService.similaritySearch(
                            input.paperId(), input.query(), input.limit());
                    return chunks.stream()
                            .map(c -> new PaperChunkOutput(input.paperId(), truncate(c, 500)))
                            .toList();
                })
                .description("""
                        Search within a specific paper for content relevant to a query.
                        Returns ranked text chunks from that paper only.
                        Use this when you need to deep-dive into a specific paper's content,
                        e.g. to understand its methodology, find specific claims, or compare with other papers.
                        limit should be 3-6.""")
                .inputType(GetPaperChunksInput.class)
                .build();
    }

    // ── listLibraryPapers ──

    @Bean
    public ToolCallback listLibraryPapersTool(ObjectProvider<PaperService> paperServiceProvider) {
        return FunctionToolCallback.<ListLibraryPapersInput, List<ListLibraryPapersOutput>>builder(
                "listLibraryPapers",
                input -> {
                    Paper.PaperStatus status = statusFromString(input.status());
                    return paperServiceProvider.getObject().searchPapers(input.query(), status, input.tag()).stream()
                            .map(p -> new ListLibraryPapersOutput(
                                    p.getId(), p.getTitle(),
                                    p.getAuthors() != null ? p.getAuthors() : "Unknown",
                                    p.getStatus().name(),
                                    PaperService.parseTags(p.getTags()),
                                    p.getSummary() != null ? truncate(p.getSummary(), 200) : null))
                            .toList();
                })
                .description("""
                        List papers in the library, optionally filtered by query, status, or tag.
                        Use this to discover what papers are available, find papers by topic,
                        or check the library inventory. Do NOT use this for detailed content questions —
                        use searchLibrary or getPaperChunks for that.
                        query/tag/status are all optional — omit to list all papers.
                        status can be: READY, PROCESSING, ERROR.""")
                .inputType(ListLibraryPapersInput.class)
                .build();
    }

    // ── searchExternal ──

    @Bean
    public ToolCallback searchExternalTool(DiscoveryService discoveryService) {
        return FunctionToolCallback.<SearchExternalInput, List<DiscoveryResult>>builder(
                "searchExternal",
                input -> discoveryService.search(input.query(), input.source(), input.limit()))
                .description("""
                        Search external academic databases for papers NOT in the local library.
                        source can be: "arxiv", "semantic-scholar", "pubmed", "dblp", or "all".
                        Returns titles, authors, year, abstract, source, and DOI.
                        Use this when the user asks about papers that may not be in their library,
                        or when the local searchLibrary returns insufficient results.
                        limit should be 5-10.""")
                .inputType(SearchExternalInput.class)
                .build();
    }

    // ── Aggregated bean for ChatService injection ──

    @Bean("ragChatTools")
    List<ToolCallback> ragChatTools(
            ToolCallback searchLibraryTool,
            ToolCallback getPaperInfoTool,
            ToolCallback getPaperChunksTool,
            ToolCallback listLibraryPapersTool,
            ToolCallback searchExternalTool
    ) {
        return List.of(searchLibraryTool, getPaperInfoTool, getPaperChunksTool,
                listLibraryPapersTool, searchExternalTool);
    }

    // ── Tool Input/Output Records ──

    public record SearchLibraryInput(String query, String tag, int limit) {
        public SearchLibraryInput {
            if (limit <= 0) limit = 6;
        }
    }

    public record SearchLibraryOutput(long paperId, String paperTitle, int chunkIndex, String snippet, double score) {}

    public record GetPaperInfoInput(long paperId) {}

    public record PaperInfoOutput(long id, String title, String authors, String publishedAt,
                                  String summary, List<String> tags, String doi, String status) {}

    public record GetPaperChunksInput(long paperId, String query, int limit) {
        public GetPaperChunksInput {
            if (limit <= 0) limit = 5;
        }
    }

    public record PaperChunkOutput(long paperId, String content) {}

    public record ListLibraryPapersInput(String query, String status, String tag) {}

    public record ListLibraryPapersOutput(long id, String title, String authors, String status,
                                          List<String> tags, String summaryPreview) {}

    public record SearchExternalInput(String query, String source, int limit) {
        public SearchExternalInput {
            if (limit <= 0) limit = 8;
            if (source == null || source.isBlank()) source = "all";
        }
    }

    // ── Helpers ──

    private static String truncate(String text, int maxLen) {
        if (text == null || text.isBlank()) return "";
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }

    private static Paper.PaperStatus statusFromString(String status) {
        if (status == null || status.isBlank()) return null;
        try { return Paper.PaperStatus.valueOf(status.toUpperCase().replace('-', '_')); }
        catch (IllegalArgumentException e) { return null; }
    }
}
