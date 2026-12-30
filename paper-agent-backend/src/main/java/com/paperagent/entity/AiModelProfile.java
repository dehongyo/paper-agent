package com.paperagent.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "ai_model_profile")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AiModelProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "base_url", nullable = false, length = 500)
    private String baseUrl;

    @Column(name = "api_key", nullable = false, columnDefinition = "TEXT")
    private String apiKey;

    @Column(name = "chat_model", nullable = false, length = 160)
    private String chatModel;

    @Column(nullable = false)
    private Double temperature;

    @Column(name = "custom_embedding", nullable = false)
    private boolean customEmbedding;

    @Column(name = "embedding_base_url", length = 500)
    private String embeddingBaseUrl;

    @Column(name = "embedding_api_key", columnDefinition = "TEXT")
    private String embeddingApiKey;

    @Column(name = "embedding_model", length = 160)
    private String embeddingModel;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
        if (temperature == null) {
            temperature = 0.7;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
