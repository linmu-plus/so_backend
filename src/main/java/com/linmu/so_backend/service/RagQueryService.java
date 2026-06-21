package com.linmu.so_backend.service;

import com.linmu.so_backend.ConfigLoader;
import com.linmu.so_backend.EmbedModel;
import com.linmu.so_backend.controller.dto.SearchHit;
import com.linmu.so_backend.repository.RagRepository;
import com.linmu.so_backend.repository.model.ChunkSearchResult;
import com.linmu.so_backend.repository.model.Document;
import com.openai.models.embeddings.CreateEmbeddingResponse;
import com.openai.models.embeddings.Embedding;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * RAG 检索服务
 *
 * <p>将用户的自然语言问题转为向量，在 DuckDB 中执行余弦相似度检索，
 * 返回 Top-K 个最相关的文本块。
 *
 * <p>处理流程：
 * <ol>
 *   <li>将查询文本调用 Embedding API 转为 float[1024]</li>
 *   <li>调用 {@link RagRepository#searchSimilarChunks} 进行向量检索</li>
 *   <li>将 ChunkSearchResult 转为带业务字段的 SearchHit</li>
 *   <li>按距离升序排列（越相似的越靠前）</li>
 * </ol>
 *
 * <p>依赖组件：
 * <ul>
 *   <li>{@link EmbedModel} - Embedding API 客户端（与入库共用）</li>
 *   <li>{@link RagRepository} - 持久层（含向量检索）</li>
 * </ul>
 */
@Service
public class RagQueryService {

    private static final Logger log = LoggerFactory.getLogger(RagQueryService.class);

    /** 内容预览最大字符数 */
    private static final int PREVIEW_MAX_LENGTH = 200;

    private final EmbedModel embedModel;
    private final RagRepository ragRepository;

    public RagQueryService(ConfigLoader configLoader, RagRepository ragRepository) {
        this.embedModel = new EmbedModel(configLoader);
        this.ragRepository = ragRepository;
    }

    /**
     * 相似度检索（全局）
     *
     * <p>在所有文档的所有 chunk 中检索最相似的 topK 个。
     *
     * @param query 用户查询文本
     * @param topK 返回结果数量（建议 3~10）
     * @return 检索结果列表，按相似度降序
     */
    public List<SearchHit> search(String query, int topK) {
        if (query == null || query.trim().isEmpty()) {
            throw new IllegalArgumentException("查询文本不能为空");
        }
        if (topK <= 0) {
            topK = 5;
        }
        if (topK > 100) {
            topK = 100; // 限制最大返回数
        }

        log.info("RAG 检索: query=\"{}\", topK={}", abbreviate(query, 50), topK);

        // 1. 向量化查询
        float[] queryVector = embedQuery(query);
        log.debug("查询向量化完成: {} 维", queryVector.length);

        // 2. 向量检索
        List<ChunkSearchResult> rawResults = ragRepository.searchSimilarChunks(queryVector, topK);
        log.info("向量检索完成: {} 个候选", rawResults.size());

        // 3. 转换为 SearchHit（附加文件名、相似度等）
        List<SearchHit> hits = enrichResults(rawResults);
        log.info("RAG 检索完成: 返回 {} 条", hits.size());
        return hits;
    }

    /**
     * 相似度检索（限定文档）
     *
     * <p>只在指定 docId 的文档中检索，适用于"在某个文档中查找"的场景。
     *
     * @param query 查询文本
     * @param docId 文档 ID
     * @param topK 返回数量
     * @return 检索结果列表
     */
    public List<SearchHit> searchInDocument(String query, Integer docId, int topK) {
        if (query == null || query.trim().isEmpty()) {
            throw new IllegalArgumentException("查询文本不能为空");
        }
        if (docId == null) {
            throw new IllegalArgumentException("docId 不能为空");
        }
        if (topK <= 0) topK = 5;
        if (topK > 100) topK = 100;

        log.info("RAG 文档内检索: docId={}, query=\"{}\", topK={}",
                docId, abbreviate(query, 50), topK);

        float[] queryVector = embedQuery(query);
        List<ChunkSearchResult> rawResults =
                ragRepository.searchSimilarChunksInDoc(queryVector, docId, topK);

        return enrichResults(rawResults);
    }

    // ==================== 私有辅助方法 ====================

    /**
     * 将查询文本转为向量
     */
    private float[] embedQuery(String query) {
        CreateEmbeddingResponse response = embedModel.embedBatch(Collections.singletonList(query));
        List<Embedding> results = response.data();
        if (results.isEmpty()) {
            throw new RuntimeException("Embedding API 返回空结果");
        }

        // 单条结果，按 index 排序取第一条
        results.sort((a, b) -> Long.compare(a.index(), b.index()));
        List<Float> vector = results.get(0).embedding();
        float[] array = new float[vector.size()];
        for (int i = 0; i < vector.size(); i++) {
            array[i] = vector.get(i);
        }
        return array;
    }

    /**
     * 为检索结果附加业务信息（文件名、相似度、预览）
     *
     * <p>为了避免 N+1 查询，批量获取所有命中文档的元信息。
     */
    private List<SearchHit> enrichResults(List<ChunkSearchResult> rawResults) {
        if (rawResults.isEmpty()) {
            return Collections.emptyList();
        }

        // 1. 收集涉及的 docId
        List<Integer> docIds = rawResults.stream()
                .map(ChunkSearchResult::getDocId)
                .distinct()
                .collect(Collectors.toList());

        // 2. 批量查询文档元信息，构建 docId -> fileName 映射
        Map<Integer, String> docIdToFileName = new java.util.HashMap<>();
        for (Integer docId : docIds) {
            Document doc = ragRepository.getDocumentById(docId);
            if (doc != null) {
                docIdToFileName.put(docId, doc.getFileName());
            }
        }

        // 3. 组装 SearchHit
        List<SearchHit> hits = new ArrayList<>(rawResults.size());
        for (ChunkSearchResult r : rawResults) {
            double distance = r.getDistance() != null ? r.getDistance() : 0.0;
            double similarity = 1.0 - distance; // 余弦距离 → 余弦相似度

            SearchHit hit = new SearchHit()
                    .setChunkId(r.getId())
                    .setDocId(r.getDocId())
                    .setFileName(docIdToFileName.getOrDefault(r.getDocId(), "未知文档"))
                    .setChunkIndex(r.getChunkIndex())
                    .setContent(r.getContent())
                    .setContentPreview(preview(r.getContent(), PREVIEW_MAX_LENGTH))
                    .setDistance(distance)
                    .setSimilarity(similarity);
            hits.add(hit);
        }

        return hits;
    }

    /**
     * 生成内容预览（过长时省略号截断）
     */
    private String preview(String content, int maxLength) {
        if (content == null) return "";
        if (content.length() <= maxLength) return content;
        return content.substring(0, maxLength) + "...";
    }

    /**
     * 文本摘要（用于日志）
     */
    private String abbreviate(String s, int maxLength) {
        if (s == null) return "";
        if (s.length() <= maxLength) return s;
        return s.substring(0, maxLength) + "...";
    }
}
