package com.linmu.so_backend.service;

import com.linmu.so_backend.ConfigLoader;
import com.linmu.so_backend.EmbedModel;
import com.linmu.so_backend.TextLoader;
import com.linmu.so_backend.TextSplitter;
import com.linmu.so_backend.repository.RagRepository;
import com.linmu.so_backend.repository.model.Chunk;
import com.linmu.so_backend.repository.model.Document;
import com.openai.models.embeddings.CreateEmbeddingResponse;
import com.openai.models.embeddings.Embedding;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * RAG 数据入库服务
 *
 * <p>负责将本地文本文件经过"解析→分割→向量化→持久化"的完整流程入库到 DuckDB。
 *
 * <p>处理流程：
 * <ol>
 *   <li>解析（Parse）：使用 {@link TextLoader} 读取文件内容</li>
 *   <li>分割（Split）：使用 {@link TextSplitter} 将长文本切分为适当大小的块</li>
 *   <li>向量化（Embed）：使用 {@link EmbedModel} 调用 Embedding API 生成向量</li>
 *   <li>持久化（Persist）：使用 {@link RagRepository} 写入 DuckDB</li>
 * </ol>
 *
 * <p>依赖组件：
 * <ul>
 *   <li>{@link TextLoader}：静态工具类，读取本地文本文件</li>
 *   <li>{@link TextSplitter}：递归字符分割器</li>
 *   <li>{@link EmbedModel}：基于 OpenAI SDK 的 Embedding 客户端</li>
 *   <li>{@link RagRepository}：持久化服务</li>
 * </ul>
 */
@Service
public class RagIngestService {

    private static final Logger log = LoggerFactory.getLogger(RagIngestService.class);

    private final EmbedModel embedModel;
    private final TextSplitter textSplitter;
    private final RagRepository ragRepository;

    /**
     * 构造函数，通过 Spring 注入依赖
     *
     * <p>TextLoader 是静态工具类，无需注入；
     * TextSplitter 是无状态工具类，按需实例化。
     *
     * @param configLoader 配置加载器（用于构建 EmbedModel）
     * @param ragRepository RAG 持久层服务
     */
    public RagIngestService(ConfigLoader configLoader, RagRepository ragRepository) {
        this.embedModel = new EmbedModel(configLoader);
        this.textSplitter = new TextSplitter();
        this.ragRepository = ragRepository;
    }

    /**
     * 处理本地文件（解析→分割→向量化→持久化）
     *
     * <p>支持自定义文件名：当 customFileName 为空（null 或 ""）时，
     * 自动回退到使用文件路径中的原始文件名。
     *
     * @param filePath 本地文件的完整路径
     * @param customFileName 自定义文件名，传入 null 或空字符串时使用原文件名
     * @return 持久化后的文档 ID
     * @throws IOException 文件读取失败时抛出
     * @throws IllegalArgumentException 文件不存在时抛出
     */
    public int ingestFile(String filePath, String customFileName) throws IOException {
        log.info("开始处理文件: {}", filePath);

        // ========== Step 1: 解析文件 ==========
        File file = new File(filePath);
        if (!file.exists()) {
            throw new IllegalArgumentException("文件不存在: " + filePath);
        }
        if (!file.isFile()) {
            throw new IllegalArgumentException("路径不是文件: " + filePath);
        }

        String content = TextLoader.loadText(filePath);
        log.info("文件解析完成: {} ({} 字符)", filePath, content.length());

        // 自定义文件名优先，为空时回退到原文件名
        String fileName = (customFileName == null || customFileName.trim().isEmpty())
                ? file.getName()
                : customFileName;
        log.debug("使用文件名: {}", fileName);

        return ingestText(content, fileName, filePath, (int) file.length());
    }

    /**
     * 处理文本内容（分割→向量化→持久化）
     *
     * <p>适用于已经读取好文本内容的场景，例如来自网络的文本。
     *
     * @param content 文本内容
     * @param fileName 文件名（用于 Document.fileName）
     * @return 持久化后的文档 ID
     */
    public int ingestText(String content, String fileName) {
        return ingestText(content, fileName, null, null);
    }

    /**
     * 处理文本内容（完整版本）
     *
     * @param content 文本内容
     * @param fileName 文件名
     * @param filePath 文件路径（可空，用于去重识别）
     * @param fileSize 文件大小（可空）
     * @return 持久化后的文档 ID
     */
    public int ingestText(String content, String fileName, String filePath, Integer fileSize) {
        // ========== Step 2: 分割文本 ==========
        List<String> chunkTexts = textSplitter.split(content);
        log.info("文本分割完成: {} 个块", chunkTexts.size());

        if (chunkTexts.isEmpty()) {
            log.warn("文本内容为空，跳过入库: {}", fileName);
            throw new IllegalArgumentException("文本内容为空: " + fileName);
        }

        // ========== Step 3: 向量化 ==========
        List<float[]> embeddings = embedTexts(chunkTexts);
        log.info("向量化完成: {} 个向量，每个 {} 维",
                embeddings.size(),
                embeddings.isEmpty() ? 0 : embeddings.get(0).length);

        // ========== Step 4: 持久化 ==========
        int docId = persistDocument(fileName, filePath, fileSize, chunkTexts, embeddings);
        log.info("文档入库完成: docId={}, chunks={}", docId, chunkTexts.size());

        return docId;
    }

    /**
     * 重新入库（先删除旧记录再入库）
     *
     * <p>适用于文件被修改后需要更新向量库的场景。
     *
     * @param filePath 文件路径
     * @return 新的文档 ID
     */
    public int reingestFile(String filePath) throws IOException {
        Document existing = ragRepository.getDocumentByFilePath(filePath);
        if (existing != null) {
            log.info("删除已存在的文档: docId={}, path={}", existing.getId(), filePath);
            ragRepository.deleteDocument(existing.getId());
        }
        return ingestFile(filePath, null);
    }

    /**
     * 根据文件路径删除入库记录
     *
     * <p>仅删除数据库记录（documents + chunks），不会删除磁盘上的文件。
     * 如需同时删除磁盘文件，调用方应自行处理。
     *
     * @param filePath 文件路径
     * @return 删除结果（包含被删除的 chunk 数量、文档信息等）
     * @throws IllegalArgumentException 文件未入库时抛出
     */
    public DeleteResult deleteByFilePath(String filePath) {
        log.info("删除文档: filePath={}", filePath);

        Document document = ragRepository.getDocumentByFilePath(filePath);
        if (document == null) {
            throw new IllegalArgumentException("文件未入库: " + filePath);
        }

        int docId = document.getId();
        int chunkCount = ragRepository.deleteDocument(docId);
        log.info("删除完成: docId={}, chunks={}", docId, chunkCount);

        return new DeleteResult()
                .setDocId(docId)
                .setFileName(document.getFileName())
                .setFilePath(document.getFilePath())
                .setChunkCount(chunkCount);
    }

    /**
     * 根据 docId 删除入库记录
     *
     * @param docId 文档 ID
     * @return 删除结果
     * @throws IllegalArgumentException 文档不存在时抛出
     */
    public DeleteResult deleteByDocId(Integer docId) {
        log.info("删除文档: docId={}", docId);

        Document document = ragRepository.getDocumentById(docId);
        if (document == null) {
            throw new IllegalArgumentException("文档不存在: docId=" + docId);
        }

        int chunkCount = ragRepository.deleteDocument(docId);
        log.info("删除完成: docId={}, chunks={}", docId, chunkCount);

        return new DeleteResult()
                .setDocId(docId)
                .setFileName(document.getFileName())
                .setFilePath(document.getFilePath())
                .setChunkCount(chunkCount);
    }

    /**
     * 删除结果封装
     */
    @lombok.Data
    @lombok.experimental.Accessors(chain = true)
    public static class DeleteResult {
        private Integer docId;
        private String fileName;
        private String filePath;
        private Integer chunkCount;
    }

    /**
     * 检查文件是否已入库
     *
     * @param filePath 文件路径
     * @return 是否已入库
     */
    public boolean isIngested(String filePath) {
        return ragRepository.getDocumentByFilePath(filePath) != null;
    }

    /**
     * 获取已入库的文档信息
     *
     * @param filePath 文件路径
     * @return 文档实体，未入库则返回 null
     */
    public Document getDocumentByPath(String filePath) {
        return ragRepository.getDocumentByFilePath(filePath);
    }

    /**
     * 根据 docId 查询文档
     *
     * @param docId 文档 ID
     * @return 文档实体（不存在时返回 null）
     */
    public Document getDocumentById(Integer docId) {
        if (docId == null || docId <= 0) {
            return null;
        }
        return ragRepository.getDocumentById(docId);
    }

    /**
     * 分页查询所有文档
     *
     * @param offset  偏移量（从 0 开始）
     * @param limit   每页大小
     * @param fileExt 文件扩展名过滤（null 不过滤）
     * @return 分页结果（含总数与列表）
     */
    public DocumentPage listAllDocuments(int offset, int limit, String fileExt) {
        int total = ragRepository.countDocuments(fileExt);
        List<Document> documents = total == 0
                ? Collections.emptyList()
                : ragRepository.getAllDocumentsPaged(offset, limit, fileExt);
        return new DocumentPage(total, documents);
    }

    /**
     * 文档分页结果
     */
    @lombok.Data
    @lombok.AllArgsConstructor
    public static class DocumentPage {
        private int total;
        private List<Document> documents;
    }

    // ==================== 私有辅助方法 ====================

    /**
     * 批量文本向量化
     *
     * <p>调用 EmbedModel 的批量接口，将 List<String> 转为 List<float[]>。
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

    /**
     * 持久化文档和文本块
     *
     * <p>步骤：
     * <ol>
     *   <li>创建 Document 记录并获取 docId</li>
     *   <li>逐个插入 Chunk（包含向量）</li>
     *   <li>建立 Chunk 之间的双向链表指针</li>
     * </ol>
     *
     * @param fileName 文件名
     * @param filePath 文件路径
     * @param fileSize 文件大小
     * @param chunkTexts 文本块列表
     * @param embeddings 对应的向量列表
     * @return 文档 ID
     */
    private int persistDocument(String fileName, String filePath, Integer fileSize,
                                  List<String> chunkTexts, List<float[]> embeddings) {
        // 1. 创建 Document
        Document document = new Document()
                .setFileName(fileName)
                .setFilePath(filePath)
                .setFileSize(fileSize);
        int docId = ragRepository.saveDocument(document);
        log.debug("Document 创建: id={}", docId);

        // 2. 插入所有 Chunk（含向量）
        List<Integer> chunkIds = new ArrayList<>(chunkTexts.size());
        for (int i = 0; i < chunkTexts.size(); i++) {
            Chunk chunk = new Chunk()
                    .setDocId(docId)
                    .setChunkIndex(i)
                    .setContent(chunkTexts.get(i))
                    .setEmbedding(embeddings.get(i));
            int chunkId = ragRepository.saveChunk(chunk);
            chunkIds.add(chunkId);
        }
        log.debug("Chunk 插入完成: {} 个", chunkIds.size());

        // 3. 建立双向链表指针（前一块、后一块）
        for (int i = 0; i < chunkIds.size(); i++) {
            Integer previousId = (i > 0) ? chunkIds.get(i - 1) : null;
            Integer nextId = (i < chunkIds.size() - 1) ? chunkIds.get(i + 1) : null;

            Chunk pointer = new Chunk()
                    .setId(chunkIds.get(i))
                    .setPreviousChunkId(previousId)
                    .setNextChunkId(nextId);
            ragRepository.updateChunkPointers(pointer);
        }
        log.debug("Chunk 双向链表指针建立完成");

        return docId;
    }
}
