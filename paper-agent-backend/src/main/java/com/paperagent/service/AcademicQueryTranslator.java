package com.paperagent.service;

import com.paperagent.entity.AiModelProfile;
import com.paperagent.repository.AiModelProfileRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Translates Chinese (or mixed Chinese-English) research queries into standard English
 * academic search keywords so international repositories (arXiv, Semantic Scholar, PubMed,
 * Unpaywall, OpenAlex) recall global English literature accurately.
 *
 * Three-tier resilience:
 * 1. Active user-configured LLM profile (fast /chat/completions HTTP call with 4s timeout)
 * 2. Public translation API fallback (MyMemory zh-CN -> en, no API key required)
 * 3. Built-in 150+ term offline Chinese-English academic dictionary
 */
@Slf4j
@Component
public class AcademicQueryTranslator {

    private static final Pattern CJK_PATTERN = Pattern.compile("[\\p{IsHan}]");
    private static final Pattern ASCII_TOKEN_PATTERN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9.\\-+]*");
    private static final int MAX_CACHE_SIZE = 1024;

    private static final Set<String> QUERY_FILLER_WORDS = Set.of(
            "the", "a", "an", "of", "for", "in", "on", "at", "to", "from", "by", "with",
            "about", "into", "over", "after", "before", "between", "under", "through",
            "papers", "paper", "articles", "article", "related", "research", "studies", "study"
    );

    private static final List<Map.Entry<String, String>> OFFLINE_ACADEMIC_DICT;

    static {
        Map<String, String> raw = new LinkedHashMap<>();
        // AI / LLM / NLP
        raw.put("检索增强生成", "retrieval augmented generation");
        raw.put("大语言模型", "large language model");
        raw.put("大型语言模型", "large language model");
        raw.put("大模型", "large language model");
        raw.put("语言模型", "language model");
        raw.put("自然语言处理", "natural language processing");
        raw.put("强化学习", "reinforcement learning");
        raw.put("人类反馈强化学习", "reinforcement learning human feedback");
        raw.put("后训练", "post-training");
        raw.put("预训练", "pre-training");
        raw.put("微调", "fine-tuning");
        raw.put("指令微调", "instruction tuning");
        raw.put("思维链", "chain of thought");
        raw.put("慢思考", "reasoning");
        raw.put("测试时计算", "test-time compute scaling");
        raw.put("推理加速", "inference acceleration");
        raw.put("推理", "reasoning");
        raw.put("多智能体", "multi-agent");
        raw.put("智能体", "autonomous agent");
        raw.put("代理", "agent");
        raw.put("具身智能", "embodied intelligence");
        raw.put("视觉语言动作", "vision language action");
        raw.put("视觉语言", "vision language");
        raw.put("多模态", "multimodal");
        raw.put("跨模态", "cross-modal");
        raw.put("知识图谱", "knowledge graph");
        raw.put("图神经网络", "graph neural network");
        raw.put("卷积神经网络", "convolutional neural network");
        raw.put("循环神经网络", "recurrent neural network");
        raw.put("神经网络", "neural network");
        raw.put("深度学习", "deep learning");
        raw.put("机器学习", "machine learning");
        raw.put("联邦学习", "federated learning");
        raw.put("对比学习", "contrastive learning");
        raw.put("自监督学习", "self-supervised learning");
        raw.put("无监督学习", "unsupervised learning");
        raw.put("迁移学习", "transfer learning");
        raw.put("持续学习", "continual learning");
        raw.put("元学习", "meta-learning");
        raw.put("扩散模型", "diffusion model");
        raw.put("生成对抗网络", "generative adversarial network");
        raw.put("生成式", "generative");
        raw.put("注意力机制", "attention mechanism");
        raw.put("自注意力", "self-attention");
        raw.put("知识蒸馏", "knowledge distillation");
        raw.put("蒸馏", "distillation");
        raw.put("模型压缩", "model compression");
        raw.put("剪枝", "pruning");
        raw.put("量化", "quantization");
        raw.put("幻觉", "hallucination");
        raw.put("对齐", "alignment");
        raw.put("安全性", "safety");
        raw.put("鲁棒性", "robustness");
        raw.put("可解释性", "interpretability");
        raw.put("提示工程", "prompt engineering");
        raw.put("提示词", "prompt");
        raw.put("上下文学习", "in-context learning");
        raw.put("长上下文", "long context");
        raw.put("代码生成", "code generation");
        raw.put("问答系统", "question answering");
        raw.put("问答", "question answering");
        raw.put("机器翻译", "machine translation");
        raw.put("情感分析", "sentiment analysis");
        raw.put("信息抽取", "information extraction");
        raw.put("命名实体识别", "named entity recognition");
        raw.put("推荐系统", "recommender system");
        raw.put("时间序列", "time series");
        raw.put("异常检测", "anomaly detection");
        raw.put("向量检索", "vector retrieval");
        raw.put("语义检索", "semantic retrieval");
        raw.put("信息检索", "information retrieval");
        raw.put("混合检索", "hybrid retrieval");

        // CV / Robotics / Autonomous Systems
        raw.put("计算机视觉", "computer vision");
        raw.put("目标检测", "object detection");
        raw.put("图像分割", "image segmentation");
        raw.put("语义分割", "semantic segmentation");
        raw.put("实例分割", "instance segmentation");
        raw.put("图像生成", "image generation");
        raw.put("视频生成", "video generation");
        raw.put("三维重建", "3D reconstruction");
        raw.put("点云", "point cloud");
        raw.put("自动驾驶", "autonomous driving");
        raw.put("机器人", "robotics");
        raw.put("无人机", "unmanned aerial vehicle");

        // Biomedical / Medicine / PubMed core
        raw.put("生物医学", "biomedical");
        raw.put("医学影像", "medical imaging");
        raw.put("临床试验", "clinical trial");
        raw.put("临床诊断", "clinical diagnosis");
        raw.put("临床", "clinical");
        raw.put("诊断", "diagnosis");
        raw.put("预后", "prognosis");
        raw.put("治疗", "therapy");
        raw.put("免疫治疗", "immunotherapy");
        raw.put("靶向治疗", "targeted therapy");
        raw.put("肿瘤", "tumor oncology");
        raw.put("癌症", "cancer");
        raw.put("肺癌", "lung cancer");
        raw.put("乳腺癌", "breast cancer");
        raw.put("肝癌", "liver cancer");
        raw.put("胃癌", "gastric cancer");
        raw.put("结直肠癌", "colorectal cancer");
        raw.put("白血病", "leukemia");
        raw.put("心血管", "cardiovascular");
        raw.put("冠脉", "coronary");
        raw.put("心脏病", "heart disease");
        raw.put("脑卒中", "stroke");
        raw.put("糖尿病", "diabetes");
        raw.put("高血压", "hypertension");
        raw.put("阿尔茨海默", "Alzheimer disease");
        raw.put("帕金森", "Parkinson disease");
        raw.put("抑郁症", "depression");
        raw.put("自闭症", "autism");
        raw.put("超声", "ultrasound");
        raw.put("核磁共振", "magnetic resonance imaging");
        raw.put("病理", "pathology");
        raw.put("单细胞", "single-cell");
        raw.put("转录组", "transcriptomics");
        raw.put("转录", "transcription");
        raw.put("基因组", "genomics");
        raw.put("基因编辑", "gene editing");
        raw.put("基因", "gene");
        raw.put("蛋白质结构", "protein structure");
        raw.put("蛋白质", "protein");
        raw.put("分子对接", "molecular docking");
        raw.put("药物发现", "drug discovery");
        raw.put("药物研发", "drug discovery");
        raw.put("疫苗", "vaccine");
        raw.put("肠道菌群", "gut microbiota");
        raw.put("微生物", "microbiome");
        raw.put("干细胞", "stem cell");
        raw.put("细胞凋亡", "apoptosis");
        raw.put("炎症", "inflammation");
        raw.put("生物标志物", "biomarker");

        // Science / Engineering / General Academic
        raw.put("量子计算", "quantum computing");
        raw.put("量子", "quantum");
        raw.put("固态电池", "solid-state battery");
        raw.put("锂电池", "lithium battery");
        raw.put("电池", "battery");
        raw.put("钙钛矿", "perovskite");
        raw.put("催化剂", "catalyst");
        raw.put("超导", "superconductor");
        raw.put("材料科学", "materials science");
        raw.put("气候变化", "climate change");
        raw.put("碳中和", "carbon neutrality");
        raw.put("区块链", "blockchain");
        raw.put("网络安全", "cybersecurity");
        raw.put("隐私保护", "privacy preserving");
        raw.put("云计算", "cloud computing");
        raw.put("边缘计算", "edge computing");
        raw.put("数据库", "database");
        raw.put("分布式", "distributed");

        // Common academic modifiers
        raw.put("文献综述", "literature review");
        raw.put("综述", "survey");
        raw.put("进展", "advances");
        raw.put("基准测试", "benchmark");
        raw.put("评估", "evaluation");
        raw.put("评测", "benchmark");
        raw.put("架构", "architecture");
        raw.put("算法", "algorithm");
        raw.put("优化", "optimization");
        raw.put("预测", "prediction");
        raw.put("分类", "classification");
        raw.put("聚类", "clustering");
        raw.put("检测", "detection");
        raw.put("识别", "recognition");
        raw.put("合成", "synthesis");
        raw.put("仿真", "simulation");
        raw.put("控制", "control");
        raw.put("检索", "retrieval");
        raw.put("生成", "generation");
        raw.put("模型", "model");
        raw.put("系统", "system");
        raw.put("网络", "network");
        raw.put("数据", "data");
        raw.put("分析", "analysis");

        List<Map.Entry<String, String>> entries = new ArrayList<>(raw.entrySet());
        // Sort longest Chinese phrase first for greedy matching
        entries.sort(Comparator.<Map.Entry<String, String>>comparingInt(e -> e.getKey().length()).reversed());
        OFFLINE_ACADEMIC_DICT = List.copyOf(entries);
    }

    private final AiModelProfileRepository profileRepository;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final Map<String, String> translationCache = new ConcurrentHashMap<>();
    private final Map<String, String> zhTranslationCache = new ConcurrentHashMap<>();

    public AcademicQueryTranslator() {
        this(null, new ObjectMapper());
    }

    @Autowired
    public AcademicQueryTranslator(
            AiModelProfileRepository profileRepository,
            ObjectMapper objectMapper
    ) {
        this.profileRepository = profileRepository;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public static boolean containsChinese(String query) {
        return query != null && CJK_PATTERN.matcher(query).find();
    }

    /**
     * Translates a Chinese or mixed Chinese-English query into clean English academic keywords.
     * Returns the original query unchanged if it contains no Chinese characters.
     */
    public String toEnglishQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return rawQuery;
        }
        String trimmed = rawQuery.trim();
        if (!containsChinese(trimmed)) {
            return trimmed;
        }

        String cacheKey = trimmed.toLowerCase(Locale.ROOT);
        String cached = translationCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        // Tier 1: Active configured LLM
        String translated = tryTranslateWithActiveLlm(trimmed);

        // Tier 2: Public translation API fallback (zero-key)
        if (!isValidEnglishQuery(translated)) {
            translated = tryTranslateWithPublicApi(trimmed);
        }

        // Tier 3: Built-in offline academic dictionary
        if (!isValidEnglishQuery(translated)) {
            translated = translateWithOfflineDictionary(trimmed);
        }

        if (isValidEnglishQuery(translated)) {
            String normalized = cleanAndCompactEnglishKeywords(translated);
            if (translationCache.size() > MAX_CACHE_SIZE) {
                translationCache.clear();
            }
            translationCache.put(cacheKey, normalized);
            log.info("Translated Chinese academic query '{}' -> '{}'", trimmed, normalized);
            return normalized;
        }

        return trimmed;
    }

    /**
     * Converts an English query into Chinese academic search terms when searching specifically for Chinese literature.
     * If the query already contains Chinese characters, returns it unchanged.
     */
    public String toChineseQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return rawQuery;
        }
        String trimmed = rawQuery.trim();
        if (containsChinese(trimmed)) {
            return trimmed;
        }
        String cacheKey = trimmed.toLowerCase(Locale.ROOT);
        String cached = zhTranslationCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        // Reverse offline dictionary lookup for common English terms/acronyms
        String lower = " " + trimmed.toLowerCase(Locale.ROOT) + " ";
        StringBuilder zhBuilder = new StringBuilder();
        Map<String, String> acronymMap = Map.of(
                "rag", "检索增强生成",
                "llm", "大语言模型",
                "llms", "大语言模型",
                "gnn", "图神经网络",
                "rlhf", "强化学习",
                "vla", "具身智能 视觉语言动作",
                "nlp", "自然语言处理",
                "cv", "计算机视觉"
        );
        for (String tok : trimmed.toLowerCase(Locale.ROOT).split("\\s+")) {
            if (acronymMap.containsKey(tok)) {
                zhBuilder.append(acronymMap.get(tok)).append(' ');
            }
        }
        for (Map.Entry<String, String> entry : OFFLINE_ACADEMIC_DICT) {
            String en = entry.getValue().toLowerCase(Locale.ROOT);
            if (en.length() >= 4 && lower.contains(" " + en + " ")) {
                zhBuilder.append(entry.getKey()).append(' ');
            }
        }

        String candidate = zhBuilder.toString().trim();
        if (!containsChinese(candidate)) {
            // Public API en -> zh-CN fallback
            try {
                String encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8);
                URI uri = URI.create("https://api.mymemory.translated.net/get?q=" + encoded + "&langpair=en%7Czh-CN");
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(uri)
                        .timeout(Duration.ofMillis(3000))
                        .header("User-Agent", "PaperAgent/1.0")
                        .GET()
                        .build();
                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                    JsonNode root = objectMapper.readTree(resp.body());
                    String text = root.path("responseData").path("translatedText").asText("").trim();
                    if (containsChinese(text)) {
                        candidate = text;
                    }
                }
            } catch (Exception ignored) {
            }
        }

        String finalZh = containsChinese(candidate) ? candidate : trimmed;
        if (zhTranslationCache.size() > MAX_CACHE_SIZE) {
            zhTranslationCache.clear();
        }
        zhTranslationCache.put(cacheKey, finalZh);
        return finalZh;
    }

    private String tryTranslateWithActiveLlm(String query) {
        if (profileRepository == null) {
            return null;
        }
        try {
            Optional<AiModelProfile> activeOpt = profileRepository.findFirstByActiveTrueOrderByUpdatedAtDesc();
            if (activeOpt.isEmpty()) {
                return null;
            }
            AiModelProfile profile = activeOpt.get();
            if (profile.getBaseUrl() == null || profile.getBaseUrl().isBlank()
                    || profile.getApiKey() == null || profile.getApiKey().isBlank()
                    || profile.getChatModel() == null || profile.getChatModel().isBlank()) {
                return null;
            }

            String endpoint = normalizeBaseUrl(profile.getBaseUrl()) + "/chat/completions";
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", profile.getChatModel().trim());
            body.put("temperature", 0.1);
            body.put("max_tokens", 64);
            body.put("messages", List.of(
                    Map.of(
                            "role", "system",
                            "content", "Translate the user's Chinese academic literature search query into concise, standard English academic search keywords (2-7 core terms, space-separated). Preserve existing English acronyms (e.g. LLM, RAG, GNN, MRI, CRISPR). Output ONLY the English keywords with no quotes, no punctuation, and no explanation."
                    ),
                    Map.of("role", "user", "content", query)
            ));

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofMillis(3800))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + profile.getApiKey().trim())
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                JsonNode root = objectMapper.readTree(resp.body());
                String content = root.path("choices").path(0).path("message").path("content").asText("");
                return sanitizeCandidate(content);
            }
        } catch (Exception e) {
            log.debug("LLM academic query translation skipped: {}", e.getMessage());
        }
        return null;
    }

    private String tryTranslateWithPublicApi(String query) {
        try {
            String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8);
            URI uri = URI.create("https://api.mymemory.translated.net/get?q=" + encoded + "&langpair=zh-CN%7Cen");
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(uri)
                    .timeout(Duration.ofMillis(3200))
                    .header("User-Agent", "PaperAgent/1.0")
                    .GET()
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                JsonNode root = objectMapper.readTree(resp.body());
                String text = root.path("responseData").path("translatedText").asText("");
                if (!text.isBlank() && !text.toUpperCase(Locale.ROOT).contains("MYMEMORY WARNING")) {
                    return sanitizeCandidate(text);
                }
            }
        } catch (Exception e) {
            log.debug("Public API query translation skipped: {}", e.getMessage());
        }
        return null;
    }

    static String translateWithOfflineDictionary(String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        Set<String> phrases = new LinkedHashSet<>();

        // 1. Preserve any embedded English acronyms or model names (e.g. "GraphRAG", "GPT-4", "3D")
        Matcher asciiMatcher = ASCII_TOKEN_PATTERN.matcher(query);
        while (asciiMatcher.find()) {
            phrases.add(asciiMatcher.group());
        }

        // 2. Greedy longest-phrase dictionary scan over Chinese segments
        String working = query;
        for (Map.Entry<String, String> entry : OFFLINE_ACADEMIC_DICT) {
            String zh = entry.getKey();
            if (working.contains(zh)) {
                phrases.add(entry.getValue());
                working = working.replace(zh, " ");
            }
        }

        if (phrases.isEmpty()) {
            return null;
        }
        return cleanAndCompactEnglishKeywords(String.join(" ", phrases));
    }

    private static String sanitizeCandidate(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        // Strip <think>...</think> blocks if a reasoning model emitted inline thought tags
        String cleaned = raw.replaceAll("(?s)<think>.*?</think>", " ")
                .replaceAll("[\"'`“”‘’()\\[\\]{}:;,.?!，。？！、；：（）【】]", " ")
                .replaceAll("[\\p{IsHan}]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return cleaned.isEmpty() ? null : cleaned;
    }

    static String cleanAndCompactEnglishKeywords(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String[] rawTokens = text.split("\\s+");
        Set<String> seenLower = new LinkedHashSet<>();
        List<String> kept = new ArrayList<>();
        for (String token : rawTokens) {
            String cleaned = token.replaceAll("^[^A-Za-z0-9]+|[^A-Za-z0-9+\\-]+$", "");
            if (cleaned.isEmpty()) continue;
            String lower = cleaned.toLowerCase(Locale.ROOT);
            if (QUERY_FILLER_WORDS.contains(lower)) continue;
            if (seenLower.add(lower)) {
                kept.add(cleaned);
            }
            if (kept.size() >= 8) {
                break;
            }
        }
        if (kept.isEmpty()) {
            return text.trim();
        }
        return String.join(" ", kept);
    }

    private static boolean isValidEnglishQuery(String candidate) {
        if (candidate == null || candidate.isBlank()) {
            return false;
        }
        if (containsChinese(candidate)) {
            return false;
        }
        int letters = 0;
        for (int i = 0; i < candidate.length(); i++) {
            char c = candidate.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                letters++;
            }
        }
        return letters >= 2;
    }

    private static String normalizeBaseUrl(String url) {
        String trimmed = url.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
