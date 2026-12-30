package com.paperagent.service;

import com.paperagent.dto.ModelConfigRequest;
import com.paperagent.dto.ModelConfigResponse;
import com.paperagent.dto.ModelProfileSummary;
import com.paperagent.dto.ModelProfileUpsertRequest;
import com.paperagent.dto.ModelTestRequest;
import com.paperagent.dto.ModelTestResponse;
import com.paperagent.entity.AiModelProfile;
import com.paperagent.repository.AiModelProfileRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Service
public class ModelConfigService {

    private static final String LEGACY_LOCAL_CONFIG_FILENAME = "ai-model.local.json";

    private final AiModelProfileRepository profileRepository;
    private final ObjectProvider<ChatModel> defaultChatModelProvider;
    private final ObjectProvider<EmbeddingModel> defaultEmbeddingModelProvider;
    private final ObjectProvider<ToolCallingManager> toolCallingManagerProvider;
    private final ObjectMapper objectMapper;
    private final Environment environment;

    private final String defaultBaseUrl;
    private final String defaultApiKey;
    private final String defaultChatModel;
    private final Double defaultTemperature;
    private final String defaultEmbeddingModel;

    private final AtomicReference<Long> loadedProfileIdRef = new AtomicReference<>();
    private final AtomicReference<ChatModel> customChatModelRef = new AtomicReference<>();
    private final AtomicReference<EmbeddingModel> customEmbeddingModelRef = new AtomicReference<>();

    public ModelConfigService(
            AiModelProfileRepository profileRepository,
            @Qualifier("openAiChatModel") ObjectProvider<ChatModel> defaultChatModelProvider,
            @Qualifier("openAiEmbeddingModel") ObjectProvider<EmbeddingModel> defaultEmbeddingModelProvider,
            ObjectProvider<ToolCallingManager> toolCallingManagerProvider,
            ObjectMapper objectMapper,
            Environment environment,
            @Value("${spring.ai.openai.base-url:https://dashscope.aliyuncs.com/compatible-mode/v1}") String defaultBaseUrl,
            @Value("${spring.ai.openai.api-key:}") String defaultApiKey,
            @Value("${spring.ai.openai.chat.options.model:qwen-plus}") String defaultChatModel,
            @Value("${spring.ai.openai.chat.options.temperature:0.7}") Double defaultTemperature,
            @Value("${spring.ai.openai.embedding.options.model:text-embedding-v4}") String defaultEmbeddingModel
    ) {
        this.profileRepository = profileRepository;
        this.defaultChatModelProvider = defaultChatModelProvider;
        this.defaultEmbeddingModelProvider = defaultEmbeddingModelProvider;
        this.toolCallingManagerProvider = toolCallingManagerProvider;
        this.objectMapper = objectMapper;
        this.environment = environment;
        this.defaultBaseUrl = normalizeBaseUrl(defaultBaseUrl);
        this.defaultApiKey = defaultApiKey != null ? defaultApiKey.trim() : "";
        this.defaultChatModel = defaultChatModel != null ? defaultChatModel.trim() : "qwen-plus";
        this.defaultTemperature = defaultTemperature != null ? defaultTemperature : 0.7;
        this.defaultEmbeddingModel = defaultEmbeddingModel != null ? defaultEmbeddingModel.trim() : "text-embedding-v4";
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void initializeOnStartup() {
        if (environment != null && environment.acceptsProfiles(Profiles.of("test"))) {
            return;
        }
        try {
            if (profileRepository.count() == 0) {
                migrateFromLocalJsonIfPresent();
            }
            List<AiModelProfile> all = profileRepository.findAllByOrderByCreatedAtAsc();
            if (!all.isEmpty() && all.stream().noneMatch(AiModelProfile::isActive)) {
                AiModelProfile first = all.get(0);
                first.setActive(true);
                profileRepository.save(first);
            }
            profileRepository.findFirstByActiveTrueOrderByUpdatedAtDesc().ifPresent(active -> {
                applyRuntimeModels(active);
                log.info("Restored active AI model profile from PostgreSQL: id={}, name='{}', model={}",
                        active.getId(), active.getName(), active.getChatModel());
            });
        } catch (Exception e) {
            log.warn("Failed to initialize persisted AI model profiles on startup: {}", e.getMessage());
        }
    }

    private void migrateFromLocalJsonIfPresent() {
        String userDir = System.getProperty("user.dir", ".");
        List<Path> candidates = List.of(
                Paths.get(userDir, "paper-agent-backend", LEGACY_LOCAL_CONFIG_FILENAME).toAbsolutePath().normalize(),
                Paths.get(userDir, LEGACY_LOCAL_CONFIG_FILENAME).toAbsolutePath().normalize()
        );

        for (Path path : candidates) {
            if (!Files.exists(path)) continue;
            try {
                String json = Files.readString(path);
                JsonNode root = objectMapper.readTree(json);
                if (root == null || root.isMissingNode()) continue;

                if (root.has("profiles") && root.get("profiles").isArray()) {
                    String activeLegacyId = root.path("activeProfileId").asText("");
                    int imported = 0;
                    for (JsonNode node : root.get("profiles")) {
                        String baseUrl = normalizeBaseUrl(node.path("baseUrl").asText(""));
                        String apiKey = node.path("apiKey").asText("");
                        String chatModel = node.path("chatModel").asText("");
                        if (!isNonBlank(baseUrl) || !isNonBlank(apiKey) || !isNonBlank(chatModel)) continue;

                        String legacyId = node.path("id").asText("");
                        String name = node.path("name").asText(chatModel);
                        double temp = node.path("temperature").asDouble(defaultTemperature);
                        boolean customEmb = node.path("customEmbedding").asBoolean(false);
                        String embUrl = normalizeBaseUrl(node.path("embeddingBaseUrl").asText(baseUrl));
                        String embKey = node.path("embeddingApiKey").asText(apiKey);
                        String embModel = node.path("embeddingModel").asText(defaultEmbeddingModel);

                        AiModelProfile entity = AiModelProfile.builder()
                                .name(isNonBlank(name) ? name.trim() : chatModel.trim())
                                .baseUrl(baseUrl)
                                .apiKey(apiKey.trim())
                                .chatModel(chatModel.trim())
                                .temperature(temp)
                                .customEmbedding(customEmb)
                                .embeddingBaseUrl(customEmb ? embUrl : null)
                                .embeddingApiKey(customEmb ? embKey : null)
                                .embeddingModel(customEmb ? embModel : null)
                                .active(Objects.equals(legacyId, activeLegacyId))
                                .build();
                        profileRepository.save(entity);
                        imported++;
                    }
                    if (imported > 0) {
                        log.info("Migrated {} AI model profile(s) from {} into PostgreSQL", imported, path);
                        return;
                    }
                } else if (root.has("baseUrl") && root.has("chatModel")) {
                    String baseUrl = normalizeBaseUrl(root.path("baseUrl").asText(""));
                    String apiKey = root.path("apiKey").asText("");
                    String chatModel = root.path("chatModel").asText("");
                    if (isNonBlank(baseUrl) && isNonBlank(apiKey) && isNonBlank(chatModel)) {
                        boolean customEmb = root.path("customEmbedding").asBoolean(false);
                        AiModelProfile entity = AiModelProfile.builder()
                                .name(chatModel.trim())
                                .baseUrl(baseUrl)
                                .apiKey(apiKey.trim())
                                .chatModel(chatModel.trim())
                                .temperature(root.path("temperature").asDouble(defaultTemperature))
                                .customEmbedding(customEmb)
                                .embeddingBaseUrl(customEmb ? normalizeBaseUrl(root.path("embeddingBaseUrl").asText(baseUrl)) : null)
                                .embeddingApiKey(customEmb ? root.path("embeddingApiKey").asText(apiKey) : null)
                                .embeddingModel(customEmb ? root.path("embeddingModel").asText(defaultEmbeddingModel) : null)
                                .active(true)
                                .build();
                        profileRepository.save(entity);
                        log.info("Migrated legacy v1 AI model config from {} into PostgreSQL", path);
                        return;
                    }
                }
            } catch (Exception e) {
                log.warn("Failed to migrate legacy {}: {}", path, e.getMessage());
            }
        }
    }

    public ChatModel resolveChatModel() {
        ChatModel activeCustom = customChatModelRef.get();
        if (activeCustom != null) {
            return activeCustom;
        }
        Optional<AiModelProfile> activeOpt = profileRepository.findFirstByActiveTrueOrderByUpdatedAtDesc();
        if (activeOpt.isPresent()) {
            synchronized (this) {
                activeCustom = customChatModelRef.get();
                if (activeCustom == null) {
                    applyRuntimeModels(activeOpt.get());
                    activeCustom = customChatModelRef.get();
                }
                if (activeCustom != null) {
                    return activeCustom;
                }
            }
        }
        ChatModel fallback = defaultChatModelProvider.getIfAvailable();
        if (fallback == null) {
            throw new IllegalStateException("No ChatModel configured");
        }
        return fallback;
    }

    public EmbeddingModel resolveEmbeddingModel() {
        EmbeddingModel activeCustom = customEmbeddingModelRef.get();
        if (activeCustom != null) {
            return activeCustom;
        }
        Optional<AiModelProfile> activeOpt = profileRepository.findFirstByActiveTrueOrderByUpdatedAtDesc();
        if (activeOpt.isPresent() && activeOpt.get().isCustomEmbedding()) {
            synchronized (this) {
                activeCustom = customEmbeddingModelRef.get();
                if (activeCustom == null) {
                    applyRuntimeModels(activeOpt.get());
                    activeCustom = customEmbeddingModelRef.get();
                }
                if (activeCustom != null) {
                    return activeCustom;
                }
            }
        }
        EmbeddingModel fallback = defaultEmbeddingModelProvider.getIfAvailable();
        if (fallback == null) {
            throw new IllegalStateException("No EmbeddingModel configured");
        }
        return fallback;
    }

    @Transactional(readOnly = true)
    public ModelConfigResponse getCurrentConfig() {
        List<AiModelProfile> allProfiles = profileRepository.findAllByOrderByCreatedAtAsc();
        Optional<AiModelProfile> activeOpt = allProfiles.stream()
                .filter(AiModelProfile::isActive)
                .findFirst();
        if (activeOpt.isEmpty() && !allProfiles.isEmpty()) {
            activeOpt = Optional.of(allProfiles.get(0));
        }

        Long activeId = activeOpt.map(AiModelProfile::getId).orElse(null);

        List<ModelProfileSummary> summaries = allProfiles.stream()
                .map(p -> toSummary(p, Objects.equals(p.getId(), activeId)))
                .toList();

        if (activeOpt.isPresent()) {
            AiModelProfile active = activeOpt.get();
            String embUrl = active.isCustomEmbedding() && isNonBlank(active.getEmbeddingBaseUrl())
                    ? active.getEmbeddingBaseUrl()
                    : defaultBaseUrl;
            String embKey = active.isCustomEmbedding() && isNonBlank(active.getEmbeddingApiKey())
                    ? active.getEmbeddingApiKey()
                    : defaultApiKey;
            String embModel = active.isCustomEmbedding() && isNonBlank(active.getEmbeddingModel())
                    ? active.getEmbeddingModel()
                    : defaultEmbeddingModel;

            return new ModelConfigResponse(
                    active.getBaseUrl(),
                    isNonBlank(active.getApiKey()),
                    maskApiKey(active.getApiKey()),
                    active.getChatModel(),
                    active.getTemperature() != null ? active.getTemperature() : defaultTemperature,
                    active.isCustomEmbedding(),
                    embUrl,
                    isNonBlank(embKey),
                    maskApiKey(embKey),
                    embModel,
                    "custom",
                    String.valueOf(active.getId()),
                    active.getName(),
                    defaultBaseUrl,
                    defaultChatModel,
                    defaultEmbeddingModel,
                    isNonBlank(defaultApiKey),
                    maskApiKey(defaultApiKey),
                    summaries
            );
        }

        return new ModelConfigResponse(
                defaultBaseUrl,
                false,
                "",
                "",
                defaultTemperature,
                false,
                defaultBaseUrl,
                isNonBlank(defaultApiKey),
                maskApiKey(defaultApiKey),
                defaultEmbeddingModel,
                "empty",
                null,
                null,
                defaultBaseUrl,
                defaultChatModel,
                defaultEmbeddingModel,
                isNonBlank(defaultApiKey),
                maskApiKey(defaultApiKey),
                summaries
        );
    }

    private ModelProfileSummary toSummary(AiModelProfile p, boolean active) {
        String embUrl = p.isCustomEmbedding() && isNonBlank(p.getEmbeddingBaseUrl()) ? p.getEmbeddingBaseUrl() : defaultBaseUrl;
        String embKey = p.isCustomEmbedding() && isNonBlank(p.getEmbeddingApiKey()) ? p.getEmbeddingApiKey() : defaultApiKey;
        String embModel = p.isCustomEmbedding() && isNonBlank(p.getEmbeddingModel()) ? p.getEmbeddingModel() : defaultEmbeddingModel;
        return new ModelProfileSummary(
                String.valueOf(p.getId()),
                p.getName(),
                p.getBaseUrl(),
                isNonBlank(p.getApiKey()),
                maskApiKey(p.getApiKey()),
                p.getChatModel(),
                p.getTemperature() != null ? p.getTemperature() : defaultTemperature,
                p.isCustomEmbedding(),
                embUrl,
                isNonBlank(embKey),
                maskApiKey(embKey),
                embModel,
                active,
                p.getUpdatedAt() != null ? p.getUpdatedAt().toString() : null
        );
    }

    /**
     * Always creates a brand-new profile row in PostgreSQL (never overwrites existing profiles).
     * If request.id() is provided (e.g. "Save as New Profile" from an existing one), its stored key
     * can be reused when request.apiKey() is left blank.
     */
    @Transactional
    public synchronized ModelConfigResponse createProfile(ModelProfileUpsertRequest request) {
        AiModelProfile sourceRef = parseProfileId(request.id())
                .flatMap(profileRepository::findById)
                .orElse(null);

        String baseUrl = isNonBlank(request.baseUrl())
                ? normalizeBaseUrl(request.baseUrl())
                : (sourceRef != null ? sourceRef.getBaseUrl() : "");
        if (!isNonBlank(baseUrl)) {
            throw new IllegalArgumentException("请填写有效的 API Base URL");
        }

        String apiKey;
        if (isNonBlank(request.apiKey())) {
            apiKey = request.apiKey().trim();
        } else if (sourceRef != null && isNonBlank(sourceRef.getApiKey())) {
            apiKey = sourceRef.getApiKey();
        } else {
            throw new IllegalArgumentException("请输入有效的 API Key");
        }

        String chatModel = isNonBlank(request.chatModel()) ? request.chatModel().trim() : "";
        if (!isNonBlank(chatModel)) {
            throw new IllegalArgumentException("请填写对话模型名称");
        }

        String name = isNonBlank(request.name()) ? request.name().trim() : chatModel;
        Double temperature = request.temperature() != null
                ? Math.max(0.0, Math.min(2.0, request.temperature()))
                : defaultTemperature;

        boolean useCustomEmb = Boolean.TRUE.equals(request.customEmbedding());
        String embBaseUrl = null;
        String embApiKey = null;
        String embModel = null;

        if (useCustomEmb) {
            embBaseUrl = isNonBlank(request.embeddingBaseUrl())
                    ? normalizeBaseUrl(request.embeddingBaseUrl())
                    : baseUrl;
            if (isNonBlank(request.embeddingApiKey())) {
                embApiKey = request.embeddingApiKey().trim();
            } else if (isNonBlank(request.apiKey())) {
                embApiKey = apiKey;
            } else if (sourceRef != null && sourceRef.isCustomEmbedding() && isNonBlank(sourceRef.getEmbeddingApiKey())) {
                embApiKey = sourceRef.getEmbeddingApiKey();
            } else {
                embApiKey = apiKey;
            }
            embModel = isNonBlank(request.embeddingModel())
                    ? request.embeddingModel().trim()
                    : defaultEmbeddingModel;
        }

        boolean isFirstProfile = profileRepository.count() == 0;
        boolean shouldActivate = isFirstProfile || request.activate() == null || Boolean.TRUE.equals(request.activate());

        if (shouldActivate) {
            deactivateAllProfiles();
        }

        AiModelProfile created = AiModelProfile.builder()
                .name(name)
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .chatModel(chatModel)
                .temperature(temperature)
                .customEmbedding(useCustomEmb)
                .embeddingBaseUrl(embBaseUrl)
                .embeddingApiKey(embApiKey)
                .embeddingModel(embModel)
                .active(shouldActivate)
                .build();

        created = profileRepository.saveAndFlush(created);

        if (shouldActivate) {
            applyRuntimeModels(created);
        }

        log.info("Created new AI model profile id={}, name='{}', model={}, active={}",
                created.getId(), created.getName(), created.getChatModel(), created.isActive());
        return getCurrentConfig();
    }

    /**
     * Updates an existing profile row by ID in PostgreSQL.
     */
    @Transactional
    public synchronized ModelConfigResponse updateProfile(String idStr, ModelProfileUpsertRequest request) {
        Long id = parseProfileId(idStr)
                .orElseThrow(() -> new IllegalArgumentException("无效的配置 ID：" + idStr));
        AiModelProfile existing = profileRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("未找到对应的模型配置：" + idStr));

        String baseUrl = isNonBlank(request.baseUrl())
                ? normalizeBaseUrl(request.baseUrl())
                : existing.getBaseUrl();
        if (!isNonBlank(baseUrl)) {
            throw new IllegalArgumentException("请填写有效的 API Base URL");
        }

        String apiKey = isNonBlank(request.apiKey())
                ? request.apiKey().trim()
                : existing.getApiKey();
        if (!isNonBlank(apiKey)) {
            throw new IllegalArgumentException("请输入有效的 API Key");
        }

        String chatModel = isNonBlank(request.chatModel())
                ? request.chatModel().trim()
                : existing.getChatModel();
        if (!isNonBlank(chatModel)) {
            throw new IllegalArgumentException("请填写对话模型名称");
        }

        String name = isNonBlank(request.name()) ? request.name().trim() : chatModel;
        Double temperature = request.temperature() != null
                ? Math.max(0.0, Math.min(2.0, request.temperature()))
                : (existing.getTemperature() != null ? existing.getTemperature() : defaultTemperature);

        boolean useCustomEmb = Boolean.TRUE.equals(request.customEmbedding());
        String embBaseUrl = null;
        String embApiKey = null;
        String embModel = null;

        if (useCustomEmb) {
            embBaseUrl = isNonBlank(request.embeddingBaseUrl())
                    ? normalizeBaseUrl(request.embeddingBaseUrl())
                    : baseUrl;
            if (isNonBlank(request.embeddingApiKey())) {
                embApiKey = request.embeddingApiKey().trim();
            } else if (isNonBlank(request.apiKey())) {
                embApiKey = apiKey;
            } else if (existing.isCustomEmbedding() && isNonBlank(existing.getEmbeddingApiKey())) {
                embApiKey = existing.getEmbeddingApiKey();
            } else {
                embApiKey = apiKey;
            }
            embModel = isNonBlank(request.embeddingModel())
                    ? request.embeddingModel().trim()
                    : defaultEmbeddingModel;
        }

        boolean shouldActivate = Boolean.TRUE.equals(request.activate());
        if (shouldActivate && !existing.isActive()) {
            deactivateAllProfiles();
            existing.setActive(true);
        }

        existing.setName(name);
        existing.setBaseUrl(baseUrl);
        existing.setApiKey(apiKey);
        existing.setChatModel(chatModel);
        existing.setTemperature(temperature);
        existing.setCustomEmbedding(useCustomEmb);
        existing.setEmbeddingBaseUrl(embBaseUrl);
        existing.setEmbeddingApiKey(embApiKey);
        existing.setEmbeddingModel(embModel);

        existing = profileRepository.saveAndFlush(existing);

        if (existing.isActive()) {
            applyRuntimeModels(existing);
        }

        log.info("Updated AI model profile id={}, name='{}', model={}, active={}",
                existing.getId(), existing.getName(), existing.getChatModel(), existing.isActive());
        return getCurrentConfig();
    }

    @Transactional
    public synchronized ModelConfigResponse activateProfile(String idStr) {
        Long id = parseProfileId(idStr)
                .orElseThrow(() -> new IllegalArgumentException("无效的配置 ID：" + idStr));
        AiModelProfile target = profileRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("未找到对应的模型配置：" + idStr));

        deactivateAllProfiles();
        target.setActive(true);
        target = profileRepository.saveAndFlush(target);

        applyRuntimeModels(target);
        log.info("Activated AI model profile id={}, name='{}', model={}",
                target.getId(), target.getName(), target.getChatModel());
        return getCurrentConfig();
    }

    @Transactional
    public synchronized ModelConfigResponse deleteProfile(String idStr) {
        Long id = parseProfileId(idStr)
                .orElseThrow(() -> new IllegalArgumentException("无效的配置 ID：" + idStr));
        AiModelProfile target = profileRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("未找到要删除的模型配置：" + idStr));

        boolean wasActive = target.isActive();
        profileRepository.delete(target);
        profileRepository.flush();

        if (wasActive) {
            List<AiModelProfile> remaining = profileRepository.findAllByOrderByCreatedAtAsc();
            if (!remaining.isEmpty()) {
                AiModelProfile next = remaining.get(0);
                next.setActive(true);
                next = profileRepository.saveAndFlush(next);
                applyRuntimeModels(next);
            } else {
                clearRuntimeModels();
            }
        }

        log.info("Deleted AI model profile id={}", id);
        return getCurrentConfig();
    }

    // ── Legacy single-config endpoints kept safe (never overwrite different model!) ──

    @Transactional
    public synchronized ModelConfigResponse updateConfig(ModelConfigRequest request) {
        Optional<AiModelProfile> activeOpt = profileRepository.findFirstByActiveTrueOrderByUpdatedAtDesc();
        if (activeOpt.isPresent()
                && Objects.equals(normalizeBaseUrl(request.baseUrl()), activeOpt.get().getBaseUrl())
                && Objects.equals(request.chatModel() != null ? request.chatModel().trim() : "", activeOpt.get().getChatModel())) {
            return updateProfile(String.valueOf(activeOpt.get().getId()), new ModelProfileUpsertRequest(
                    String.valueOf(activeOpt.get().getId()),
                    activeOpt.get().getName(),
                    request.baseUrl(),
                    request.apiKey(),
                    request.chatModel(),
                    request.temperature(),
                    request.customEmbedding(),
                    request.embeddingBaseUrl(),
                    request.embeddingApiKey(),
                    request.embeddingModel(),
                    true
            ));
        }
        String name = isNonBlank(request.chatModel()) ? request.chatModel().trim() : "自定义模型";
        return createProfile(new ModelProfileUpsertRequest(
                activeOpt.map(p -> String.valueOf(p.getId())).orElse(null),
                name,
                request.baseUrl(),
                request.apiKey(),
                request.chatModel(),
                request.temperature(),
                request.customEmbedding(),
                request.embeddingBaseUrl(),
                request.embeddingApiKey(),
                request.embeddingModel(),
                true
        ));
    }

    @Transactional
    public synchronized ModelConfigResponse resetToDefault() {
        profileRepository.deleteAll();
        profileRepository.flush();
        clearRuntimeModels();
        return getCurrentConfig();
    }

    @Transactional(readOnly = true)
    public ModelTestResponse testConnection(ModelTestRequest request) {
        AiModelProfile refProfile = parseProfileId(request.profileId())
                .flatMap(profileRepository::findById)
                .or(profileRepository::findFirstByActiveTrueOrderByUpdatedAtDesc)
                .orElse(null);

        String baseUrl = isNonBlank(request.baseUrl())
                ? normalizeBaseUrl(request.baseUrl())
                : (refProfile != null ? refProfile.getBaseUrl() : defaultBaseUrl);

        String apiKey;
        if (isNonBlank(request.apiKey())) {
            apiKey = request.apiKey().trim();
        } else if (refProfile != null && isNonBlank(refProfile.getApiKey())) {
            apiKey = refProfile.getApiKey();
        } else {
            apiKey = "";
        }

        String model = isNonBlank(request.chatModel())
                ? request.chatModel().trim()
                : (refProfile != null ? refProfile.getChatModel() : "");

        if (!isNonBlank(baseUrl)) {
            return ModelTestResponse.chatOnly(false, 0, model, null, "请填写 API Base URL");
        }
        if (!isNonBlank(apiKey)) {
            return ModelTestResponse.chatOnly(false, 0, model, null, "请填写 API Key");
        }
        if (!isNonBlank(model)) {
            return ModelTestResponse.chatOnly(false, 0, model, null, "请填写对话模型名称");
        }

        long start = System.currentTimeMillis();
        boolean chatOk;
        String chatMsg;
        String replyPreview = null;
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", model);
            payload.put("messages", List.of(Map.of("role", "user", "content", "Reply with OK")));
            payload.put("max_tokens", 12);

            String endpoint = baseUrl.endsWith("/chat/completions")
                    ? baseUrl
                    : baseUrl + "/chat/completions";

            HttpRequest httpReq = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(25))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                    .build();

            HttpResponse<String> response = client.send(httpReq, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                chatOk = true;
                replyPreview = extractReplyPreview(response.body());
                chatMsg = "对话模型连接通过（HTTP " + response.statusCode() + "）";
            } else {
                chatOk = false;
                chatMsg = explainHttpError(response.statusCode(), response.body(), model);
            }
        } catch (Exception e) {
            chatOk = false;
            chatMsg = "对话接口请求异常：" + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }

        boolean testEmbedding = Boolean.TRUE.equals(request.customEmbedding());
        if (!testEmbedding) {
            long latency = System.currentTimeMillis() - start;
            return ModelTestResponse.chatOnly(chatOk, latency, model, replyPreview, chatMsg);
        }

        String embBaseUrl = isNonBlank(request.embeddingBaseUrl())
                ? normalizeBaseUrl(request.embeddingBaseUrl())
                : baseUrl;
        String embApiKey;
        if (isNonBlank(request.embeddingApiKey())) {
            embApiKey = request.embeddingApiKey().trim();
        } else if (isNonBlank(request.apiKey())) {
            embApiKey = apiKey;
        } else if (refProfile != null && refProfile.isCustomEmbedding() && isNonBlank(refProfile.getEmbeddingApiKey())) {
            embApiKey = refProfile.getEmbeddingApiKey();
        } else {
            embApiKey = apiKey;
        }
        String embModel = isNonBlank(request.embeddingModel())
                ? request.embeddingModel().trim()
                : defaultEmbeddingModel;

        boolean embOk = false;
        Integer embDims = null;
        String embMsg;
        try {
            Map<String, Object> embPayload = new LinkedHashMap<>();
            embPayload.put("model", embModel);
            embPayload.put("input", "embedding connectivity test");
            embPayload.put("dimensions", 1024);

            String embEndpoint = embBaseUrl.endsWith("/embeddings")
                    ? embBaseUrl
                    : embBaseUrl + "/embeddings";

            HttpRequest embReq = HttpRequest.newBuilder()
                    .uri(URI.create(embEndpoint))
                    .timeout(Duration.ofSeconds(25))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + embApiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(embPayload)))
                    .build();

            HttpResponse<String> embRes = client.send(embReq, HttpResponse.BodyHandlers.ofString());
            if (embRes.statusCode() >= 200 && embRes.statusCode() < 300) {
                embDims = extractEmbeddingDimensions(embRes.body());
                if (embDims != null && embDims != 1024) {
                    embOk = false;
                    embMsg = "向量模型 [" + embModel + "] 返回维度为 " + embDims + "，与数据库 pgvector(1024) 不匹配";
                } else {
                    embOk = true;
                    embMsg = "向量模型 [" + embModel + "] 连接通过" + (embDims != null ? "（" + embDims + " 维）" : "");
                }
            } else {
                embOk = false;
                embMsg = "向量模型失败：" + explainHttpError(embRes.statusCode(), embRes.body(), embModel);
            }
        } catch (Exception e) {
            embOk = false;
            embMsg = "向量接口请求异常：" + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }

        long latency = System.currentTimeMillis() - start;
        return new ModelTestResponse(
                chatOk && embOk,
                latency,
                model,
                replyPreview,
                chatMsg,
                true,
                embOk,
                embDims,
                embMsg
        );
    }

    private void deactivateAllProfiles() {
        List<AiModelProfile> activeList = profileRepository.findAllByOrderByCreatedAtAsc().stream()
                .filter(AiModelProfile::isActive)
                .toList();
        if (!activeList.isEmpty()) {
            for (AiModelProfile p : activeList) {
                p.setActive(false);
            }
            profileRepository.saveAllAndFlush(activeList);
        }
    }

    private void applyRuntimeModels(AiModelProfile profile) {
        ChatModel rebuiltChat = buildOpenAiChatModel(profile);
        EmbeddingModel rebuiltEmb = profile.isCustomEmbedding() ? buildOpenAiEmbeddingModel(profile) : null;
        loadedProfileIdRef.set(profile.getId());
        customChatModelRef.set(rebuiltChat);
        customEmbeddingModelRef.set(rebuiltEmb);
    }

    private void clearRuntimeModels() {
        loadedProfileIdRef.set(null);
        customChatModelRef.set(null);
        customEmbeddingModelRef.set(null);
    }

    private Optional<Long> parseProfileId(String raw) {
        if (!isNonBlank(raw)) return Optional.empty();
        try {
            return Optional.of(Long.parseLong(raw.trim()));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private ChatModel buildOpenAiChatModel(AiModelProfile cfg) {
        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .baseUrl(normalizeBaseUrl(cfg.getBaseUrl()))
                .apiKey(cfg.getApiKey())
                .model(cfg.getChatModel())
                .temperature(cfg.getTemperature() != null ? cfg.getTemperature() : defaultTemperature)
                .timeout(Duration.ofMinutes(5))
                .build();

        OpenAiChatModel.Builder builder = OpenAiChatModel.builder().options(options);
        ToolCallingManager tcm = toolCallingManagerProvider.getIfAvailable();
        if (tcm != null) {
            builder.toolCallingManager(tcm);
        }
        return builder.build();
    }

    private EmbeddingModel buildOpenAiEmbeddingModel(AiModelProfile cfg) {
        OpenAiEmbeddingOptions options = OpenAiEmbeddingOptions.builder()
                .baseUrl(normalizeBaseUrl(isNonBlank(cfg.getEmbeddingBaseUrl()) ? cfg.getEmbeddingBaseUrl() : cfg.getBaseUrl()))
                .apiKey(isNonBlank(cfg.getEmbeddingApiKey()) ? cfg.getEmbeddingApiKey() : cfg.getApiKey())
                .model(isNonBlank(cfg.getEmbeddingModel()) ? cfg.getEmbeddingModel() : defaultEmbeddingModel)
                .dimensions(1024)
                .timeout(Duration.ofMinutes(2))
                .build();
        return OpenAiEmbeddingModel.builder().options(options).build();
    }

    private Integer extractEmbeddingDimensions(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode emb = root.path("data").path(0).path("embedding");
            if (emb.isArray()) {
                return emb.size();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private String extractReplyPreview(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            if (!content.isMissingNode() && !content.isNull()) {
                return content.asText().trim();
            }
        } catch (Exception ignored) {
        }
        return "OK";
    }

    private String explainHttpError(int status, String body, String model) {
        String code = "";
        String msg = "";
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode err = root.path("error");
            if (!err.isMissingNode()) {
                code = err.path("code").asText("");
                msg = err.path("message").asText("");
            }
        } catch (Exception ignored) {
        }

        if ("insufficient_quota".equalsIgnoreCase(code) || msg.toLowerCase().contains("quota")) {
            return "免费额度已用完或账户余额不足（HTTP " + status + "）：" + msg;
        }
        if ("access_denied".equalsIgnoreCase(code)) {
            return "当前 API Key 未开启模型 [" + model + "] 的访问权限（HTTP " + status + "）";
        }
        if (status == 401 || "invalid_api_key".equalsIgnoreCase(code)) {
            return "API Key 无效或鉴权失败（HTTP 401）" + (isNonBlank(msg) ? "：" + msg : "");
        }
        if (status == 404 || "model_not_found".equalsIgnoreCase(code)) {
            return "接口路径或模型 [" + model + "] 不存在（HTTP 404）" + (isNonBlank(msg) ? "：" + msg : "");
        }
        if (isNonBlank(msg)) {
            return "HTTP " + status + "：" + msg;
        }
        return "请求失败（HTTP " + status + "）";
    }

    static String normalizeBaseUrl(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    static String maskApiKey(String key) {
        if (key == null || key.isBlank()) return "";
        String trimmed = key.trim();
        if (trimmed.length() <= 8) {
            return "****";
        }
        return trimmed.substring(0, Math.min(7, trimmed.length())) + "****"
                + trimmed.substring(trimmed.length() - 4);
    }

    private static boolean isNonBlank(String s) {
        return s != null && !s.isBlank();
    }
}
