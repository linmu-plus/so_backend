package com.linmu.so_backend.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linmu.so_backend.ConfigLoader;
import com.linmu.so_backend.EmbedModel;
import com.linmu.so_backend.TextLoader;
import com.linmu.so_backend.repository.GraphRepository;
import com.linmu.so_backend.repository.model.GraphDocument;
import com.linmu.so_backend.repository.model.GraphEntity;
import com.linmu.so_backend.repository.model.GraphRelationship;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.models.chat.completions.*;
import com.openai.models.embeddings.CreateEmbeddingResponse;
import com.openai.models.embeddings.Embedding;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 知识图谱构建服务
 *
 * <p>负责将文本文件经过"实体抽取→关系抽取→向量化→图谱持久化"的完整流程，
 * 构建基于 DuckDB + DuckPGQ 的知识图谱。
 *
 * <p>处理流程：
 * <ol>
 *   <li>读取文件：使用 {@link TextLoader} 读取文本内容</li>
 *   <li>实体抽取：调用 LLM + 实体抽取提示词，从文本中识别实体</li>
 *   <li>实体向量化：使用 {@link EmbedModel} 对实体描述生成向量</li>
 *   <li>实体持久化：将实体保存到 graph_entities 表</li>
 *   <li>关系抽取：调用 LLM + 关系抽取提示词，识别实体间的关系</li>
 *   <li>关系向量化：使用 {@link EmbedModel} 对关系描述生成向量</li>
 *   <li>关系持久化：将关系保存到 graph_relationships 表</li>
 *   <li>文档记录：在 graph_documents 表中记录文档元信息</li>
 * </ol>
 *
 * <p>提示词来源：
 * <ul>
 *   <li>{@code src/main/resources/prompt/entity_extraction.md}</li>
 *   <li>{@code src/main/resources/prompt/relationship_extraction.md}</li>
 * </ul>
 *
 * @see GraphRepository 图谱持久层
 * @see EmbedModel 向量模型
 * @see RagIngestService 参考其模式设计
 */
@Service
public class GraphIngestService {

    private static final Logger log = LoggerFactory.getLogger(GraphIngestService.class);

    /** 文本内容最大字符数限制 */
    private static final int MAX_CONTENT_LENGTH = 100_000;

    /** 实体抽取提示词文件路径 */
    private static final String ENTITY_EXTRACTION_PROMPT_PATH = "src/main/resources/prompt/entity_extraction.md";

    /** 关系抽取提示词文件路径 */
    private static final String RELATIONSHIP_EXTRACTION_PROMPT_PATH = "src/main/resources/prompt/relationship_extraction.md";

    private final OpenAIClient llmClient;
    private final String llmModelName;
    private final EmbedModel embedModel;
    private final GraphRepository graphRepository;
    private final ObjectMapper objectMapper;

    /** 实体抽取提示词（启动时加载） */
    private final String entityExtractionPrompt;

    /** 关系抽取提示词（启动时加载） */
    private final String relationshipExtractionPrompt;

    /**
     * 构造函数，通过 Spring 注入依赖
     *
     * @param configLoader    配置加载器（读取 LLM 和 Embedding 配置）
     * @param graphRepository 图谱持久层服务
     * @throws IOException 如果提示词文件读取失败
     */
    @Autowired
    public GraphIngestService(ConfigLoader configLoader, GraphRepository graphRepository) throws IOException {
        this.llmClient = OpenAIOkHttpClient.builder()
                .baseUrl(configLoader.getValue("LLM_BASE_URL"))
                .apiKey(configLoader.getValue("LLM_API_KEY"))
                .build();
        this.llmModelName = configLoader.getValue("LLM_MODEL_NAME");
        this.embedModel = new EmbedModel(configLoader);
        this.graphRepository = graphRepository;
        this.objectMapper = new ObjectMapper();

        /* 启动时加载提示词文件 */
        this.entityExtractionPrompt = loadPromptFile(ENTITY_EXTRACTION_PROMPT_PATH);
        this.relationshipExtractionPrompt = loadPromptFile(RELATIONSHIP_EXTRACTION_PROMPT_PATH);
        log.info("GraphIngestService 初始化完成，提示词已加载");
    }

    // ================================================================
    // ==================== 公开入口方法 ==============================
    // ================================================================

    /**
     * 处理本地文件，构建知识图谱
     *
     * <p>完整流程：读取文件 → 实体抽取 → 关系抽取 → 向量化 → 持久化
     *
     * @param filePath       本地文件的完整路径
     * @param customFileName 自定义文件名（null 或空字符串时使用原文件名）
     * @return 图谱构建结果（包含文档 ID、实体数、关系数）
     * @throws IOException              文件读取失败时抛出
     * @throws IllegalArgumentException 文件不存在或内容超长时抛出
     */
    public IngestResult ingestFile(String filePath, String customFileName) throws IOException {
        log.info("开始构建知识图谱: {}", filePath);

        // ========== Step 1: 读取文件 ==========
        File file = new File(filePath);
        if (!file.exists()) {
            throw new IllegalArgumentException("文件不存在: " + filePath);
        }
        if (!file.isFile()) {
            throw new IllegalArgumentException("路径不是文件: " + filePath);
        }

        String content = TextLoader.loadText(filePath);
        log.info("文件读取完成: {} ({} 字符)", filePath, content.length());

        // 检查内容长度限制
        if (content.length() > MAX_CONTENT_LENGTH) {
            throw new IllegalArgumentException(String.format(
                    "文本内容过长: %d 字符，最大允许 %d 字符", content.length(), MAX_CONTENT_LENGTH));
        }

        String fileName = (customFileName == null || customFileName.trim().isEmpty())
                ? file.getName()
                : customFileName;

        return ingestText(content, fileName, filePath, file.length());
    }

    /**
     * 处理文本内容，构建知识图谱
     *
     * @param content  文本内容
     * @param fileName 文件名
     * @return 图谱构建结果
     */
    public IngestResult ingestText(String content, String fileName) {
        return ingestText(content, fileName, null, null);
    }

    /**
     * 处理文本内容（完整版本）
     *
     * @param content  文本内容
     * @param fileName 文件名
     * @param filePath 文件路径（可空，用于去重识别）
     * @param fileSize 文件大小（可空）
     * @return 图谱构建结果
     */
    public IngestResult ingestText(String content, String fileName, String filePath, Long fileSize) {
        // 检查内容长度
        if (content.length() > MAX_CONTENT_LENGTH) {
            throw new IllegalArgumentException(String.format(
                    "文本内容过长: %d 字符，最大允许 %d 字符", content.length(), MAX_CONTENT_LENGTH));
        }

        // ========== Step 2: 实体抽取 ==========
        log.info("开始实体抽取...");
        List<GraphEntity> entities = extractEntities(content);
        log.info("实体抽取完成: {} 个实体", entities.size());

        if (entities.isEmpty()) {
            log.warn("未抽取到任何实体，跳过图谱构建: {}", fileName);
            throw new IllegalArgumentException("未从文本中抽取到任何实体: " + fileName);
        }

        // ========== Step 3: 持久化文档 ==========
        GraphDocument document = new GraphDocument()
                .setFileName(fileName)
                .setFilePath(filePath)
                .setFileSize(fileSize);
        int docId = graphRepository.saveGraphDocument(document);
        log.info("文档记录创建: docId={}", docId);

        // ========== Step 4: 实体向量化 + 持久化 ==========
        log.info("开始实体向量化...");
        embedAndPersistEntities(entities, docId);
        log.info("实体向量化 + 持久化完成: {} 个", entities.size());

        // ========== Step 5: 关系抽取 ==========
        log.info("开始关系抽取...");
        List<GraphRelationship> relationships = extractRelationships(content, entities);
        log.info("关系抽取完成: {} 条关系", relationships.size());

        // ========== Step 6: 关系向量化 + 持久化 ==========
        if (!relationships.isEmpty()) {
            log.info("开始关系向量化...");
            embedAndPersistRelationships(relationships, docId);
            log.info("关系向量化 + 持久化完成: {} 条", relationships.size());
        }

        log.info("知识图谱构建完成: docId={}, entities={}, relationships={}",
                docId, entities.size(), relationships.size());

        return new IngestResult(docId, entities.size(), relationships.size());
    }

    /**
     * 重新构建图谱（先删除旧记录再构建）
     *
     * @param filePath 文件路径
     * @return 新的图谱构建结果
     */
    public IngestResult reingestFile(String filePath) throws IOException {
        GraphDocument existing = graphRepository.getGraphDocumentByFilePath(filePath);
        if (existing != null) {
            log.info("删除已存在的图谱文档: docId={}, path={}", existing.getId(), filePath);
            graphRepository.deleteGraphDocument(existing.getId());
        }
        return ingestFile(filePath, null);
    }

    /**
     * 根据文件路径删除图谱记录
     *
     * @param filePath 文件路径
     * @return 删除结果
     * @throws IllegalArgumentException 文件未入库时抛出
     */
    public DeleteResult deleteByFilePath(String filePath) {
        log.info("删除图谱文档: filePath={}", filePath);

        GraphDocument document = graphRepository.getGraphDocumentByFilePath(filePath);
        if (document == null) {
            throw new IllegalArgumentException("图谱文档未入库: " + filePath);
        }

        int entityCount = graphRepository.deleteGraphDocument(document.getId());
        log.info("删除完成: docId={}, entities={}", document.getId(), entityCount);

        return new DeleteResult()
                .setDocId(document.getId())
                .setFileName(document.getFileName())
                .setFilePath(document.getFilePath())
                .setEntityCount(entityCount);
    }

    /**
     * 获取所有图谱文档列表（含实体和关系统计）
     *
     * <p>遍历所有 graph_documents，为每个文档统计实体数和关系数。
     *
     * @return 图谱文档信息列表（按 ID 排序）
     */
    public List<GraphDocumentInfo> listGraphDocuments() {
        List<GraphDocument> documents = graphRepository.getAllGraphDocuments();
        List<GraphDocumentInfo> result = new ArrayList<>(documents.size());

        for (GraphDocument doc : documents) {
            int entityCount = graphRepository.countEntitiesByDocId(doc.getId());
            int relationshipCount = graphRepository.countRelationshipsByDocId(doc.getId());

            result.add(new GraphDocumentInfo()
                    .setId(doc.getId())
                    .setFileName(doc.getFileName())
                    .setFilePath(doc.getFilePath())
                    .setFileSize(doc.getFileSize())
                    .setEntityCount(entityCount)
                    .setRelationshipCount(relationshipCount)
                    .setCreatedAt(doc.getCreatedAt()));
        }

        return result;
    }

    // ================================================================
    // ==================== 实体抽取 ==================================
    // ================================================================

    /**
     * 调用 LLM 从文本中抽取实体
     *
     * <p>使用实体抽取提示词作为系统提示，文本内容作为用户消息，
     * 调用 LLM 获取实体列表 JSON，解析后返回。
     *
     * @param text 文本内容
     * @return 抽取的实体列表（不含 ID 和向量，尚未持久化）
     */
    private List<GraphEntity> extractEntities(String text) {
        String userMessage = "现在，请从以下文本中抽取实体：\n\n" + text;
        String llmResponse = callLLM(entityExtractionPrompt, userMessage);
        return parseEntityJson(llmResponse);
    }

    /**
     * 解析 LLM 返回的实体 JSON 数组
     *
     * <p>LLM 可能返回带 markdown 代码块的 JSON，需要先清洗再解析。
     *
     * @param llmResponse LLM 原始响应文本
     * @return 实体列表
     */
    private List<GraphEntity> parseEntityJson(String llmResponse) {
        String json = stripJsonFences(llmResponse);
        try {
            List<JsonNode> nodes = objectMapper.readValue(json,
                    new TypeReference<List<JsonNode>>() {});
            List<GraphEntity> entities = new ArrayList<>();
            for (JsonNode node : nodes) {
                GraphEntity entity = new GraphEntity()
                        .setName(node.get("name").asText())
                        .setType(node.get("type").asText())
                        .setDescription(node.has("description") ? node.get("description").asText() : null);
                entities.add(entity);
            }
            return entities;
        } catch (Exception e) {
            log.error("解析实体 JSON 失败，原始响应: {}", llmResponse, e);
            throw new RuntimeException("实体 JSON 解析失败: " + e.getMessage(), e);
        }
    }

    // ================================================================
    // ==================== 关系抽取 ==================================
    // ================================================================

    /**
     * 调用 LLM 从文本和实体列表中抽取关系
     *
     * <p>使用关系抽取提示词作为系统提示，文本和实体列表作为用户消息。
     * 抽取完成后，将 LLM 返回的实体名称映射为实际数据库中的实体 ID。
     *
     * @param text     文本内容
     * @param entities 已抽取的实体列表（含已持久化后的 ID）
     * @return 关系列表（subjectId/objectId 已填充）
     */
    private List<GraphRelationship> extractRelationships(String text, List<GraphEntity> entities) {
        // 构建实体列表 JSON（只包含 name 和 type，用于提示词）
        List<Map<String, String>> entityInfoList = entities.stream()
                .map(e -> {
                    Map<String, String> map = new LinkedHashMap<>();
                    map.put("name", e.getName());
                    map.put("type", e.getType());
                    return map;
                })
                .collect(Collectors.toList());

        String entityListJson;
        try {
            entityListJson = objectMapper.writeValueAsString(entityInfoList);
        } catch (Exception e) {
            throw new RuntimeException("实体列表序列化失败", e);
        }

        String userMessage = "现在，请根据以下实体列表和文本，抽取关系：\n\n"
                + "实体列表：\n" + entityListJson + "\n\n"
                + "文本：\n" + text;

        String llmResponse = callLLM(relationshipExtractionPrompt, userMessage);
        List<GraphRelationship> relationships = parseRelationshipJson(llmResponse);

        // 将名称映射为实体 ID
        Map<String, Integer> nameToId = entities.stream()
                .collect(Collectors.toMap(
                        GraphEntity::getName,
                        GraphEntity::getId,
                        (existing, replacement) -> existing)); // 同名实体取第一个

        for (GraphRelationship rel : relationships) {
            Integer subjectId = findEntityId(nameToId, rel.getSubjectName());
            Integer objectId = findEntityId(nameToId, rel.getObjectName());
            if (subjectId == null || objectId == null) {
                log.warn("关系中的实体未在实体列表中找到: subject={}, object={}",
                        rel.getSubjectName(), rel.getObjectName());
                continue;
            }
            rel.setSubjectId(subjectId);
            rel.setObjectId(objectId);
        }

        // 过滤掉无效的关系
        relationships.removeIf(rel -> rel.getSubjectId() == null || rel.getObjectId() == null);

        return relationships;
    }

    /**
     * 解析 LLM 返回的关系 JSON 数组
     *
     * <p>注意：LLM 返回的 subject/object 是实体名称，需要后续映射为 ID。
     * 这里使用临时字段 subjectName/objectName 存储名称。
     */
    private List<GraphRelationship> parseRelationshipJson(String llmResponse) {
        String json = stripJsonFences(llmResponse);
        try {
            List<JsonNode> nodes = objectMapper.readValue(json,
                    new TypeReference<List<JsonNode>>() {});
            List<GraphRelationship> relationships = new ArrayList<>();
            for (JsonNode node : nodes) {
                GraphRelationship rel = new GraphRelationship()
                        .setSubjectName(node.get("subject").asText())
                        .setRelationType(node.get("relation").asText())
                        .setObjectName(node.get("object").asText())
                        .setDescription(node.has("description") ? node.get("description").asText() : null);
                relationships.add(rel);
            }
            return relationships;
        } catch (Exception e) {
            log.error("解析关系 JSON 失败，原始响应: {}", llmResponse, e);
            throw new RuntimeException("关系 JSON 解析失败: " + e.getMessage(), e);
        }
    }

    // ================================================================
    // ==================== 向量化 + 持久化 ===========================
    // ================================================================

    /**
     * 对实体描述和名称进行向量化，并持久化到数据库
     *
     * <p>处理流程：
     * <ol>
     *   <li>收集所有实体的描述文本和名称</li>
     *   <li>批量调用 Embedding API 为描述和名称分别生成向量</li>
     *   <li>将描述向量和名称向量设置到实体对象</li>
     *   <li>逐个保存实体到数据库（获取自增 ID）</li>
     * </ol>
     *
     * <p>为什么需要名称向量？
     * 实体描述中可能不包含实体名称（如"亚瑟"的描述可能不包含"亚瑟"），
     * 仅按描述搜索将导致按名称搜索时遗漏此类实体。
     * 名称向量专门用于按名称搜索实体，弥补描述向量的不足。
     *
     * @param entities 实体列表（会被修改：设置 embedding 和 id）
     * @param docId    来源文档 ID
     */
    private void embedAndPersistEntities(List<GraphEntity> entities, int docId) {
        // 收集描述文本
        List<String> descriptions = entities.stream()
                .map(e -> e.getDescription() != null ? e.getDescription() : e.getName())
                .collect(Collectors.toList());

        // 收集名称
        List<String> names = entities.stream()
                .map(GraphEntity::getName)
                .collect(Collectors.toList());

        // 批量向量化描述和名称
        List<float[]> descEmbeddings = embedTexts(descriptions);
        List<float[]> nameEmbeddings = embedTexts(names);

        // 设置向量和文档 ID，逐个持久化
        for (int i = 0; i < entities.size(); i++) {
            GraphEntity entity = entities.get(i);
            entity.setDescriptionEmbedding(descEmbeddings.get(i));
            entity.setNameEmbedding(nameEmbeddings.get(i));
            entity.setSourceDocId(docId);
            int entityId = graphRepository.saveGraphEntity(entity);
            entity.setId(entityId); // 回填自增 ID，供关系抽取时映射使用
        }
    }

    /**
     * 对关系描述和关系类型名称进行向量化，并持久化到数据库
     *
     * <p>为什么需要关系名称向量？
     * 关系描述中可能不包含关系类型名称（如 WORKS_AT 的描述可能不包含"工作于"），
     * 仅按描述搜索将导致按关系类型名称搜索时遗漏此类关系。
     * 关系名称向量专门用于按关系类型名称搜索，弥补描述向量的不足。
     *
     * @param relationships 关系列表（会被修改：设置 embedding 和 id）
     * @param docId         来源文档 ID
     */
    private void embedAndPersistRelationships(List<GraphRelationship> relationships, int docId) {
        // 收集描述文本
        List<String> descriptions = relationships.stream()
                .map(r -> r.getDescription() != null ? r.getDescription() : r.getRelationType())
                .collect(Collectors.toList());

        // 收集关系类型名称
        List<String> relationNames = relationships.stream()
                .map(GraphRelationship::getRelationType)
                .collect(Collectors.toList());

        // 批量向量化描述和关系名称
        List<float[]> descEmbeddings = embedTexts(descriptions);
        List<float[]> nameEmbeddings = embedTexts(relationNames);

        // 设置向量和文档 ID，逐个持久化
        for (int i = 0; i < relationships.size(); i++) {
            GraphRelationship rel = relationships.get(i);
            rel.setDescriptionEmbedding(descEmbeddings.get(i));
            rel.setRelationNameEmbedding(nameEmbeddings.get(i));
            rel.setSourceDocId(docId);
            int relId = graphRepository.saveGraphRelationship(rel);
            rel.setId(relId);
        }
    }

    // ================================================================
    // ==================== LLM 调用 =================================
    // ================================================================

    /**
     * 调用 LLM（非流式），获取完整响应文本
     *
     * <p>使用 OpenAI SDK 的同步 Chat Completion API，
     * 发送系统提示词和用户消息，返回 LLM 生成的文本。
     *
     * @param systemPrompt 系统提示词
     * @param userMessage  用户消息
     * @return LLM 返回的文本内容
     */
    private String callLLM(String systemPrompt, String userMessage) {
        ChatCompletionCreateParams params = ChatCompletionCreateParams.builder()
                .model(llmModelName)
                .addSystemMessage(systemPrompt)
                .addUserMessage(userMessage)
                .build();

        try {
            ChatCompletion completion = llmClient.chat().completions().create(params);
            String content = completion.choices().get(0).message().content().orElse("");
            log.debug("LLM 响应长度: {} 字符", content.length());
            return content;
        } catch (Exception e) {
            log.error("LLM 调用失败", e);
            throw new RuntimeException("LLM 调用失败: " + e.getMessage(), e);
        }
    }

    // ================================================================
    // ==================== 向量化 ====================================
    // ================================================================

    /**
     * 批量文本向量化
     *
     * <p>调用 EmbedModel 的批量接口，将 List&lt;String&gt; 转为 List&lt;float[]&gt;。
     *
     * @param texts 文本列表
     * @return 向量列表，与输入一一对应
     */
    private List<float[]> embedTexts(List<String> texts) {
        CreateEmbeddingResponse response = embedModel.embedBatch(texts);
        List<Embedding> embeddingResults = response.data();

        if (embeddingResults.size() != texts.size()) {
            throw new RuntimeException(String.format(
                    "Embedding 数量不匹配: 输入=%d, 输出=%d",
                    texts.size(), embeddingResults.size()));
        }

        // 按 index 排序（API 可能不保证顺序）
        embeddingResults.sort((a, b) -> Long.compare(a.index(), b.index()));

        List<float[]> result = new ArrayList<>(embeddingResults.size());
        for (Embedding embedding : embeddingResults) {
            List<Float> vector = embedding.embedding();
            float[] array = new float[vector.size()];
            for (int i = 0; i < vector.size(); i++) {
                array[i] = vector.get(i);
            }
            result.add(array);
        }
        return result;
    }

    // ================================================================
    // ==================== 工具方法 ==================================
    // ================================================================

    /**
     * 加载提示词文件
     *
     * <p>从项目根目录的相对路径读取提示词文件内容。
     *
     * @param filePath 提示词文件路径（相对于项目根目录）
     * @return 提示词文件内容
     * @throws IOException 如果文件读取失败
     */
    private String loadPromptFile(String filePath) throws IOException {
        Path path = Paths.get(filePath);
        if (!Files.exists(path)) {
            throw new IOException("提示词文件不存在: " + filePath);
        }
        String content = new String(Files.readAllBytes(path), "UTF-8");
        log.info("提示词加载成功: {} ({} 字符)", filePath, content.length());
        return content;
    }

    /**
     * 去除 LLM 响应中可能包含的 markdown 代码块标记
     *
     * <p>LLM 有时会在 JSON 外层包裹 ```json ... ```，
     * 此方法去除这些标记，提取纯 JSON 内容。
     *
     * @param response LLM 原始响应文本
     * @return 纯 JSON 字符串
     */
    private String stripJsonFences(String response) {
        if (response == null || response.isEmpty()) {
            return response;
        }
        String trimmed = response.trim();

        // 去除开头的 ```json 或 ```
        if (trimmed.startsWith("```json")) {
            trimmed = trimmed.substring(7);
        } else if (trimmed.startsWith("```")) {
            trimmed = trimmed.substring(3);
        }

        // 去除结尾的 ```
        if (trimmed.endsWith("```")) {
            trimmed = trimmed.substring(0, trimmed.length() - 3);
        }

        return trimmed.trim();
    }

    /**
     * 在名称→ID 映射中查找实体 ID
     *
     * <p>优先精确匹配，失败时尝试模糊匹配（trim + 忽略大小写）。
     *
     * @param nameToId 名称→ID 映射表
     * @param name     待查找的实体名称
     * @return 实体 ID，未找到返回 null
     */
    private Integer findEntityId(Map<String, Integer> nameToId, String name) {
        if (name == null) return null;
        // 精确匹配
        Integer id = nameToId.get(name);
        if (id != null) return id;
        // 模糊匹配（trim）
        id = nameToId.get(name.trim());
        if (id != null) return id;
        // 忽略大小写的模糊匹配
        for (Map.Entry<String, Integer> entry : nameToId.entrySet()) {
            if (entry.getKey().trim().equalsIgnoreCase(name.trim())) {
                return entry.getValue();
            }
        }
        return null;
    }

    // ================================================================
    // ==================== 结果封装类 ================================
    // ================================================================

    /**
     * 图谱构建结果
     */
    @lombok.Data
    @lombok.AllArgsConstructor
    public static class IngestResult {
        /** 图谱文档 ID */
        private int docId;
        /** 抽取的实体数量 */
        private int entityCount;
        /** 抽取的关系数量 */
        private int relationshipCount;
    }

    /**
     * 图谱删除结果
     */
    @lombok.Data
    @lombok.experimental.Accessors(chain = true)
    public static class DeleteResult {
        /** 文档 ID */
        private Integer docId;
        /** 文件名 */
        private String fileName;
        /** 文件路径 */
        private String filePath;
        /** 被删除的实体数量 */
        private Integer entityCount;
    }

    /**
     * 图谱文档列表项（含统计信息）
     */
    @lombok.Data
    @lombok.experimental.Accessors(chain = true)
    public static class GraphDocumentInfo {
        /** 文档 ID */
        private Integer id;
        /** 文件名 */
        private String fileName;
        /** 文件路径 */
        private String filePath;
        /** 文件大小（字节） */
        private Long fileSize;
        /** 实体数量 */
        private Integer entityCount;
        /** 关系数量 */
        private Integer relationshipCount;
        /** 创建时间 */
        private String createdAt;
    }
}