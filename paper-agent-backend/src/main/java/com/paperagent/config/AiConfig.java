package com.paperagent.config;

import com.paperagent.service.ModelConfigService;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.BatchingStrategy;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingOptions;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import reactor.core.publisher.Flux;

import java.util.List;

@Configuration
public class AiConfig {

    @Bean
    @Primary
    public ChatModel delegatingChatModel(ModelConfigService modelConfigService) {
        return new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                return modelConfigService.resolveChatModel().call(prompt);
            }

            @Override
            public Flux<ChatResponse> stream(Prompt prompt) {
                return modelConfigService.resolveChatModel().stream(prompt);
            }

            @Override
            public ChatOptions getDefaultOptions() {
                return modelConfigService.resolveChatModel().getDefaultOptions();
            }

            @Override
            public ChatOptions getOptions() {
                return modelConfigService.resolveChatModel().getOptions();
            }
        };
    }

    @Bean
    @Primary
    public EmbeddingModel delegatingEmbeddingModel(ModelConfigService modelConfigService) {
        return new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                return modelConfigService.resolveEmbeddingModel().call(request);
            }

            @Override
            public float[] embed(Document document) {
                return modelConfigService.resolveEmbeddingModel().embed(document);
            }

            @Override
            public float[] embed(String text) {
                return modelConfigService.resolveEmbeddingModel().embed(text);
            }

            @Override
            public List<float[]> embed(List<String> texts) {
                return modelConfigService.resolveEmbeddingModel().embed(texts);
            }

            @Override
            public List<float[]> embed(List<Document> documents, EmbeddingOptions options, BatchingStrategy batchingStrategy) {
                return modelConfigService.resolveEmbeddingModel().embed(documents, options, batchingStrategy);
            }

            @Override
            public EmbeddingResponse embedForResponse(List<String> texts) {
                return modelConfigService.resolveEmbeddingModel().embedForResponse(texts);
            }

            @Override
            public int dimensions() {
                return modelConfigService.resolveEmbeddingModel().dimensions();
            }
        };
    }

    @Bean
    public ChatClient chatClient(ChatModel delegatingChatModel) {
        return ChatClient.builder(delegatingChatModel).build();
    }
}
