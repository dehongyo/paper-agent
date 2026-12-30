package com.paperagent.service;

import com.paperagent.dto.DiscoveryResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DiscoveryServiceTest {

    @Mock
    OpenAlexClient openAlexClient;

    @Mock
    SemanticScholarClient semanticScholarClient;

    @Mock
    ArxivClient arxivClient;

    @Mock
    PubmedClient pubmedClient;

    @Mock
    UnpaywallClient unpaywallClient;

    @Mock
    DblpClient dblpClient;

    DiscoveryService discoveryService;

    @BeforeEach
    void setUp() {
        discoveryService = new DiscoveryService(
                openAlexClient,
                semanticScholarClient,
                arxivClient,
                pubmedClient,
                unpaywallClient,
                dblpClient
        );
    }

    @Test
    void allSourceAggregatesFiveEnginesDeduplicatesByDoiAndEnrichesViaUnpaywall() {
        DiscoveryResult openAlexHit = new DiscoveryResult(
                "https://openalex.org/W1",
                "OpenAlex",
                "Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks",
                List.of("Patrick Lewis", "Ethan Perez"),
                "2020",
                "Short abstract",
                "https://doi.org/10.5555/rag.2020",
                null,
                "10.5555/rag.2020",
                "NeurIPS",
                4200,
                false,
                null,
                List.of("OpenAlex")
        );

        DiscoveryResult s2DuplicateHit = new DiscoveryResult(
                "s2-rag-1",
                "Semantic Scholar",
                "Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks",
                List.of("Patrick Lewis", "Ethan Perez", "Aleksandra Piktus"),
                "2020",
                "Large pre-trained language models have been shown to store factual knowledge in their parameters.",
                "https://www.semanticscholar.org/paper/s2-rag-1",
                null,
                "https://doi.org/10.5555/RAG.2020",
                null,
                4350,
                false,
                null,
                List.of("Semantic Scholar")
        );

        DiscoveryResult arxivUniqueHit = new DiscoveryResult(
                "https://arxiv.org/abs/2312.10997",
                "arXiv",
                "Retrieval-Augmented Generation for Large Language Models: A Survey",
                List.of("Yunfan Gao"),
                "2023",
                "Comprehensive survey on RAG paradigms.",
                "https://arxiv.org/abs/2312.10997",
                "https://arxiv.org/pdf/2312.10997.pdf",
                "10.48550/arxiv.2312.10997",
                "arXiv",
                null,
                true,
                "arXiv",
                List.of("arXiv")
        );

        DiscoveryResult unpaywallResolved = new DiscoveryResult(
                "10.5555/rag.2020",
                "Unpaywall",
                "Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks",
                List.of("Patrick Lewis"),
                "2020",
                null,
                "https://proceedings.neurips.cc/rag",
                "https://proceedings.neurips.cc/paper/2020/file/rag-Paper.pdf",
                "10.5555/rag.2020",
                "NeurIPS",
                null,
                true,
                "Unpaywall",
                List.of("Unpaywall")
        );

        when(openAlexClient.search("rag", 10)).thenReturn(List.of(openAlexHit));
        when(semanticScholarClient.search("rag", 10)).thenReturn(List.of(s2DuplicateHit));
        when(arxivClient.search("rag", 10)).thenReturn(List.of(arxivUniqueHit));
        when(pubmedClient.search("rag", 10)).thenReturn(List.of());
        when(unpaywallClient.resolveByDoi("10.5555/rag.2020")).thenReturn(Optional.of(unpaywallResolved));

        List<DiscoveryResult> results = discoveryService.search("rag", "all", 10);

        assertThat(results).hasSize(2);

        // Multi-source consensus paper (OpenAlex + Semantic Scholar) ranks #1 and gets Unpaywall OA PDF
        DiscoveryResult first = results.get(0);
        assertThat(first.doi()).isEqualTo("10.5555/rag.2020");
        assertThat(first.venue()).isEqualTo("NeurIPS");
        assertThat(first.citationCount()).isEqualTo(4350);
        assertThat(first.authors()).hasSize(3);
        assertThat(first.abstractText()).contains("Large pre-trained language models");
        assertThat(first.pdfUrl()).isEqualTo("https://proceedings.neurips.cc/paper/2020/file/rag-Paper.pdf");
        assertThat(first.openAccess()).isTrue();
        assertThat(first.oaSource()).isEqualTo("Unpaywall");
        assertThat(first.matchedSources()).contains("OpenAlex", "Semantic Scholar", "Unpaywall");

        DiscoveryResult second = results.get(1);
        assertThat(second.source()).isEqualTo("arXiv");
        assertThat(second.pdfUrl()).isEqualTo("https://arxiv.org/pdf/2312.10997.pdf");
    }

    @Test
    void returnsPartialResultsWhenOneSourceFails() {
        DiscoveryResult semantic = new DiscoveryResult(
                "s2-1",
                "Semantic Scholar",
                "Paper B",
                List.of("Bob"),
                "2024",
                "Abstract B",
                "https://www.semanticscholar.org/paper/1",
                null,
                "10.1234/demo"
        );
        when(openAlexClient.search("rag", 5)).thenThrow(new RuntimeException("openalex timeout"));
        when(arxivClient.search("rag", 5)).thenThrow(new RuntimeException("arxiv down"));
        when(semanticScholarClient.search("rag", 5)).thenReturn(List.of(semantic));
        when(pubmedClient.search("rag", 5)).thenReturn(List.of());
        when(unpaywallClient.resolveByDoi("10.1234/demo")).thenReturn(Optional.empty());

        List<DiscoveryResult> results = discoveryService.search("rag", "all", 5);

        assertThat(results).hasSize(1);
        assertThat(results.get(0).title()).isEqualTo("Paper B");
    }

    @Test
    void openAlexReconstructsInvertedIndexAbstractAccurately() {
        Map<String, List<Integer>> inverted = Map.of(
                "Retrieval", List.of(0),
                "augments", List.of(1),
                "language", List.of(2),
                "models.", List.of(3)
        );
        assertThat(OpenAlexClient.reconstructAbstract(inverted))
                .isEqualTo("Retrieval augments language models.");
    }

    @Test
    void chineseQueryAutomaticallyTranslatesToEnglishForForeignSources() {
        AcademicQueryTranslator offlineTranslator = new AcademicQueryTranslator() {
            @Override
            public String toEnglishQuery(String rawQuery) {
                return AcademicQueryTranslator.translateWithOfflineDictionary(rawQuery);
            }
        };
        DiscoveryService zhDiscoveryService = new DiscoveryService(
                openAlexClient,
                semanticScholarClient,
                arxivClient,
                pubmedClient,
                unpaywallClient,
                dblpClient,
                offlineTranslator
        );

        String expectedEn = "retrieval augmented generation large language model survey";
        assertThat(zhDiscoveryService.resolveTranslatedQuery("检索增强生成大模型综述"))
                .isEqualTo(expectedEn);

        DiscoveryResult arxivPaper = new DiscoveryResult(
                "https://arxiv.org/abs/2312.10997",
                "arXiv",
                "RAG Survey for LLMs",
                List.of("Yunfan Gao"),
                "2024",
                "Survey abstract",
                "https://arxiv.org/abs/2312.10997",
                "https://arxiv.org/pdf/2312.10997.pdf",
                "10.48550/arxiv.2312.10997"
        );
        DiscoveryResult pubmedPaper = new DiscoveryResult(
                "38000001",
                "PubMed",
                "Clinical Large Language Model RAG Study",
                List.of("Jane Doe"),
                "2025",
                "Biomedical abstract",
                "https://pubmed.ncbi.nlm.nih.gov/38000001/",
                null,
                null
        );

        when(openAlexClient.search(expectedEn, 5)).thenReturn(List.of());
        when(openAlexClient.search("检索增强生成大模型综述", 8, "zh")).thenReturn(List.of());
        when(arxivClient.search(expectedEn, 5)).thenReturn(List.of(arxivPaper));
        when(semanticScholarClient.search(expectedEn, 5)).thenReturn(List.of());
        when(pubmedClient.search(expectedEn, 5)).thenReturn(List.of(pubmedPaper));

        List<DiscoveryResult> results = zhDiscoveryService.search("检索增强生成大模型综述", "all", 5);

        assertThat(results).hasSize(2);
        assertThat(results).extracting(DiscoveryResult::source).containsExactly("arXiv", "PubMed");
    }

    @Test
    void chineseOnlyModePreservesChineseQueryAndFiltersOutPureEnglishPapers() {
        DiscoveryResult chinesePaper = new DiscoveryResult(
                "https://openalex.org/W_ZH_1",
                "OpenAlex",
                "基于深度学习的医学影像肿瘤检测方法研究",
                List.of("张三", "李四"),
                "2025",
                "本文提出一种面向临床医学影像的深度学习检测模型。",
                "https://doi.org/10.1234/zh.2025",
                null,
                "10.1234/zh.2025",
                "生物医学工程学杂志",
                12,
                false,
                null,
                List.of("OpenAlex")
        );
        DiscoveryResult strayEnglishPaper = new DiscoveryResult(
                "https://openalex.org/W_EN_1",
                "OpenAlex",
                "Deep Learning in Medical Imaging",
                List.of("John Smith"),
                "2025",
                "English abstract only.",
                "https://doi.org/10.1234/en.2025",
                null,
                "10.1234/en.2025",
                "Nature Medicine",
                100,
                false,
                null,
                List.of("OpenAlex")
        );

        when(openAlexClient.search("深度学习医学影像", 5, "zh"))
                .thenReturn(List.of(chinesePaper, strayEnglishPaper));
        when(unpaywallClient.resolveByDoi("10.1234/zh.2025")).thenReturn(Optional.empty());

        List<DiscoveryResult> zhResults = discoveryService.search("深度学习医学影像", "all", 5, "zh");

        assertThat(zhResults).hasSize(1);
        assertThat(zhResults.get(0).title()).isEqualTo("基于深度学习的医学影像肿瘤检测方法研究");
    }

    @Test
    void semanticScholarAutocompleteParsesAndHydratesMetadataOn429Fallback() {
        SemanticScholarClient s2Client = new SemanticScholarClient();
        List<DiscoveryResult> parsedAuto = s2Client.parseAutocomplete(Map.of(
                "matches", List.of(
                        Map.of(
                                "id", "659bf9ce7175e1ec266ff54359e2bd76e0b7ff31",
                                "title", "Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks",
                                "authorsYear", "Lewis et al., 2020"
                        )
                )
        ));
        assertThat(parsedAuto).hasSize(1);
        assertThat(parsedAuto.get(0).year()).isEqualTo("2020");
        assertThat(parsedAuto.get(0).landingUrl())
                .isEqualTo("https://www.semanticscholar.org/paper/659bf9ce7175e1ec266ff54359e2bd76e0b7ff31");

        // Verify DiscoveryService hydrates full abstract/DOI/citations onto S2 autocomplete hits
        when(semanticScholarClient.search("rag", 5)).thenReturn(parsedAuto);
        when(openAlexClient.search("rag", 5)).thenReturn(List.of(
                new DiscoveryResult(
                        "https://openalex.org/W1",
                        "OpenAlex",
                        "Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks",
                        List.of("Patrick Lewis", "Ethan Perez"),
                        "2020",
                        "Full hydrated abstract from OpenAlex.",
                        "https://doi.org/10.5555/rag",
                        "https://proceedings.neurips.cc/rag.pdf",
                        "10.5555/rag",
                        "NeurIPS",
                        4300,
                        true,
                        "OpenAlex",
                        List.of("OpenAlex")
                )
        ));

        List<DiscoveryResult> s2TabResults = discoveryService.search("rag", "semantic-scholar", 5, "all");

        assertThat(s2TabResults).hasSize(1);
        assertThat(s2TabResults.get(0).source()).isEqualTo("Semantic Scholar");
        assertThat(s2TabResults.get(0).abstractText()).isEqualTo("Full hydrated abstract from OpenAlex.");
        assertThat(s2TabResults.get(0).citationCount()).isEqualTo(4300);
        assertThat(s2TabResults.get(0).pdfUrl()).isEqualTo("https://proceedings.neurips.cc/rag.pdf");
    }
}
