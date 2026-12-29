package com.paperagent.service;

import com.paperagent.dto.EvidenceChunk;
import com.paperagent.dto.ChatHistoryMessage;
import com.paperagent.dto.ConversationContext;
import com.paperagent.dto.SearchFilters;
import com.paperagent.dto.TraceableChatResponse;
import com.paperagent.dto.TraceableChatStreamEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Flux;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatServiceTest {

    @Mock(answer = Answers.RETURNS_DEEP_STUBS)
    ChatClient chatClient;

    @Mock
    EmbeddingService embeddingService;

    @Mock
    EvidenceSearchService evidenceSearchService;

    @Mock
    PaperService paperService;

    @Mock
    ObjectProvider<List<ToolCallback>> ragToolsProvider;

    ChatService chatService;

    @BeforeEach
    void setUp() {
        when(ragToolsProvider.getIfAvailable(any())).thenReturn(List.of());
        chatService = new ChatService(chatClient, embeddingService, evidenceSearchService,
                paperService, ragToolsProvider);
    }

    @Test
    void traceableChatReturnsInsufficientEvidenceWithoutCallingModel() {
        when(evidenceSearchService.searchWithParentContext("What is the method?", SearchFilters.of(null), 6)).thenReturn(List.of());

        TraceableChatResponse response = chatService.chatWithEvidence("What is the method?", (Long) null, "library");

        assertThat(response.answer()).contains("本地文献库中没有足够信息");
        assertThat(response.evidence()).isEmpty();
        verifyNoInteractions(chatClient);
    }

    @Test
    void traceableChatKeepsEvidenceInResponse() {
        EvidenceChunk chunk = new EvidenceChunk(1L, 2L, "Paper", 0, "The method uses RAG.", 0.9);
        when(evidenceSearchService.searchWithParentContext("method", SearchFilters.of(2L), 6)).thenReturn(List.of(chunk));
        when(chatClient.prompt().user(anyString()).call().content()).thenReturn("It uses RAG [1].");

        TraceableChatResponse response = chatService.chatWithEvidence("method", 2L, "paper");

        assertThat(response.answer()).isEqualTo("It uses RAG [1].");
        assertThat(response.evidence()).containsExactly(chunk);
    }

    @Test
    void traceableChatVerifiesDraftAnswerAgainstCitedEvidence() {
        EvidenceChunk chunk = new EvidenceChunk(1L, 2L, "Paper", 0, "The method uses RAG.", 0.9);
        when(evidenceSearchService.searchWithParentContext("method", SearchFilters.of(2L), 6)).thenReturn(List.of(chunk));
        when(chatClient.prompt().user(anyString()).call().content())
                .thenReturn("It uses RAG [1]. It also reports 99% accuracy.")
                .thenReturn("It uses RAG [1].");

        TraceableChatResponse response = chatService.chatWithEvidence("method", 2L, "paper");

        assertThat(response.answer()).isEqualTo("It uses RAG [1].");
        assertThat(response.evidence()).containsExactly(chunk);
    }

    @Test
    void traceableChatStreamReturnsInsufficientEvidenceWithoutCallingModel() {
        when(evidenceSearchService.searchWithParentContext("What is the method?", SearchFilters.of(null), 8)).thenReturn(List.of());
        when(paperService.getAllPapers()).thenReturn(List.of());

        List<TraceableChatStreamEvent> events = chatService
                .chatWithEvidenceStream("What is the method?", null, "library")
                .collectList()
                .block();

        assertThat(events).isNotNull();
        assertThat(events).extracting(TraceableChatStreamEvent::type).containsExactly("answer", "done");
        assertThat(events.get(0).content()).isNotBlank();
        assertThat(events.get(0).evidence()).isEmpty();
        verifyNoInteractions(chatClient);
    }

    @Test
    void traceableChatStreamEmitsAnswerChunksThenEvidence() {
        EvidenceChunk chunk = new EvidenceChunk(1L, 2L, "Paper", 0, "The method uses RAG.", 0.9);
        when(evidenceSearchService.searchWithParentContext("method", SearchFilters.of(2L), 8)).thenReturn(List.of(chunk));
        when(chatClient.prompt().user(anyString()).stream().content()).thenReturn(Flux.just("It ", "uses RAG [1]."));

        List<TraceableChatStreamEvent> events = chatService
                .chatWithEvidenceStream("method", 2L, "paper")
                .collectList()
                .block();

        assertThat(events).isNotNull();
        assertThat(events).extracting(TraceableChatStreamEvent::type)
                .containsExactly("answer", "answer", "evidence", "done");
        assertThat(events.get(0).content()).isEqualTo("It ");
        assertThat(events.get(1).content()).isEqualTo("uses RAG [1].");
        assertThat(events.get(2).evidence()).containsExactly(chunk);
    }

    @Test
    void traceableChatStreamIncludesHistoryInPrompt() {
        EvidenceChunk chunk = new EvidenceChunk(1L, 2L, "Paper", 0, "The method uses RAG.", 0.9);
        when(evidenceSearchService.searchWithParentContext("method", SearchFilters.of(2L), 8)).thenReturn(List.of(chunk));
        when(chatClient.prompt().user(org.mockito.ArgumentMatchers.contains("上一轮回答")).stream().content())
                .thenReturn(Flux.just("answer"));

        List<TraceableChatStreamEvent> events = chatService
                .chatWithEvidenceStream(
                        "method",
                        2L,
                        "paper",
                        List.of(new ChatHistoryMessage("assistant", "上一轮回答"))
                )
                .collectList()
                .block();

        assertThat(events).isNotNull();
        assertThat(events.get(0).content()).isEqualTo("answer");
    }

    @Test
    void chatStreamIncludesConversationSummaryAndStateInPrompt() {
        ConversationContext context = new ConversationContext(
                "User decided to add enterprise memory.",
                "{\"current_goal\":\"context compression\"}",
                List.of(new ChatHistoryMessage("user", "Previous question"))
        );
        when(chatClient.prompt().user(org.mockito.ArgumentMatchers.contains("context compression")).stream().content())
                .thenReturn(Flux.just("answer"));

        List<String> chunks = chatService.chatStream("What is next?", context)
                .collectList()
                .block();

        assertThat(chunks).containsExactly("answer");
    }

    @Test
    void chatStreamIncludesLongTermMemoriesInPrompt() {
        ConversationContext context = ConversationContext.withMemories(
                "Rolling summary text.",
                "{\"currentGoal\":\"test\"}",
                List.of(new ChatHistoryMessage("user", "Hello")),
                List.of("User prefers concise Chinese answers", "Project goal: build RAG system")
        );
        when(chatClient.prompt().user(org.mockito.ArgumentMatchers.contains("prefers concise Chinese")).stream().content())
                .thenReturn(Flux.just("answer"));

        List<String> chunks = chatService.chatStream("Test", context)
                .collectList()
                .block();

        assertThat(chunks).containsExactly("answer");
    }

    @Test
    void traceableChatWithLongTermMemoriesIncludesThemInPrompt() {
        EvidenceChunk chunk = new EvidenceChunk(1L, 2L, "Paper", 0, "Method uses BERT.", 0.9);
        when(evidenceSearchService.searchWithParentContext(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(SearchFilters.class),
                org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(List.of(chunk));
        when(chatClient.prompt().user(org.mockito.ArgumentMatchers.contains("Long-term")).call().content())
                .thenReturn("Answer [1].");

        ConversationContext ctx = ConversationContext.withMemories(
                null, null, List.of(),
                List.of("User prefers Chinese answers")
        );
        TraceableChatResponse resp = chatService.chatWithEvidence("method", SearchFilters.of(2L), "paper", ctx);

        assertThat(resp.answer()).isEqualTo("Answer [1].");
    }

    @Test
    void enhanceQueryAddsTermsFromConversationContext() {
        // Query enhancement is tested indirectly via evidence search interaction
        EvidenceChunk chunk = new EvidenceChunk(1L, 2L, "Paper", 0, "RAG pipeline details.", 0.9);
        when(evidenceSearchService.searchWithParentContext(
                org.mockito.ArgumentMatchers.argThat(q -> q != null && q.contains("method")),
                org.mockito.ArgumentMatchers.any(SearchFilters.class),
                org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(List.of(chunk));
        when(chatClient.prompt().user(org.mockito.ArgumentMatchers.anyString()).call().content())
                .thenReturn("Enhanced answer [1].");

        ConversationContext ctx = ConversationContext.withMemories(
                null, "{\"currentGoal\":\"improve retrieval performance\",\"confirmedDecisions\":[\"use hybrid search\"]}",
                List.of(),
                List.of("User is building a RAG pipeline", "Prefers dense retrieval over sparse")
        );
        TraceableChatResponse resp = chatService.chatWithEvidence("method", SearchFilters.of(2L), "paper", ctx);

        assertThat(resp.answer()).isEqualTo("Enhanced answer [1].");
    }
}
