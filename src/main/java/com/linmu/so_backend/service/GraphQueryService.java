package com.linmu.so_backend.service;

import com.linmu.so_backend.ConfigLoader;
import com.linmu.so_backend.EmbedModel;
import com.linmu.so_backend.repository.GraphRepository;
import com.linmu.so_backend.repository.model.GraphEntity;
import com.linmu.so_backend.repository.model.GraphPath;
import com.linmu.so_backend.repository.model.GraphRelationship;
import com.linmu.so_backend.repository.model.NeighborInfo;
import com.linmu.so_backend.repository.model.NeighborResult;
import com.linmu.so_backend.repository.model.PathStep;
import com.openai.models.embeddings.CreateEmbeddingResponse;
import com.openai.models.embeddings.Embedding;
import lombok.Data;
import lombok.experimental.Accessors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

/**
 * 知识图谱查询服务
 *
 * <p>提供知识图谱的实体和关系的分页查询功能。
 * 查询结果中的向量字段（descriptionEmbedding）已置空，减少网络传输开销。
 *
 * @see GraphRepository 图谱持久层
 */
@Service
public class GraphQueryService {

    private static final Logger log = LoggerFactory.getLogger(GraphQueryService.class);

    private final GraphRepository graphRepository;
    private final EmbedModel embedModel;

    /**
     * 构造函数，注入图谱持久层和向量模型
     *
     * @param graphRepository 图谱持久层
     * @param configLoader    配置加载器（用于构建 EmbedModel）
     */
    @Autowired
    public GraphQueryService(GraphRepository graphRepository, ConfigLoader configLoader) {
        this.graphRepository = graphRepository;
        this.embedModel = new EmbedModel(configLoader);
    }

    /**
     * 分页查询实体列表
     *
     * @param page 页码（从 1 开始）
     * @param size 每页大小
     * @param docId 文档 ID 过滤（null 不过滤）
     * @param type  实体类型过滤（null 不过滤）
     * @return 分页结果（含实体列表和总数）
     */
    public PageResult<GraphEntity> queryEntities(int page, int size, Integer docId, String type) {
        int offset = (page - 1) * size;
        int total = graphRepository.countGraphEntities(docId, type);
        List<GraphEntity> entities = graphRepository.getGraphEntitiesPaged(offset, size, docId, type);

        // 清除向量字段，减少网络传输开销
        for (GraphEntity entity : entities) {
            entity.setDescriptionEmbedding(null);
            entity.setNameEmbedding(null);
        }

        return new PageResult<GraphEntity>()
                .setPage(page)
                .setSize(size)
                .setTotal(total)
                .setData(entities);
    }

    /**
     * 分页查询关系列表
     *
     * @param page 页码（从 1 开始）
     * @param size 每页大小
     * @param docId 文档 ID 过滤（null 不过滤）
     * @return 分页结果（含关系列表和总数）
     */
    public PageResult<GraphRelationship> queryRelationships(int page, int size, Integer docId) {
        int offset = (page - 1) * size;
        int total = graphRepository.countGraphRelationships(docId);
        List<GraphRelationship> relationships = graphRepository.getGraphRelationshipsPaged(offset, size, docId);

        // 清除向量字段，减少网络传输开销
        for (GraphRelationship rel : relationships) {
            rel.setDescriptionEmbedding(null);
            rel.setRelationNameEmbedding(null);
        }

        return new PageResult<GraphRelationship>()
                .setPage(page)
                .setSize(size)
                .setTotal(total)
                .setData(relationships);
    }

    // ================================================================
    // ==================== 图结构查询 ================================
    // ================================================================

    /**
     * 查询实体的所有邻接节点
     *
     * <p>返回中心实体及其所有一跳邻居（含关系信息和方向），
     * 用于图谱可视化的节点展开。结果中向量字段已清除。
     *
     * @param entityId 中心实体 ID
     * @return 邻接查询结果（center + neighbors）
     */
    public NeighborResult getNeighbors(Integer entityId) {
        NeighborResult result = graphRepository.getNeighbors(entityId);

        // 清除向量字段，减少网络传输开销
        if (result.getCenter() != null) {
            result.getCenter().setDescriptionEmbedding(null);
        }
        if (result.getNeighbors() != null) {
            for (NeighborInfo info : result.getNeighbors()) {
                if (info.getNeighbor() != null) {
                    info.getNeighbor().setDescriptionEmbedding(null);
                }
                if (info.getRelationship() != null) {
                    info.getRelationship().setDescriptionEmbedding(null);
                }
            }
        }

        return result;
    }

    /**
     * 查找两个实体之间的路径
     *
     * <p>使用递归 CTE 实现图路径搜索，不依赖 DuckPGQ。
     * 结果中向量字段已清除。
     *
     * @param sourceId 起始实体 ID
     * @param targetId 目标实体 ID
     * @param maxHops  最大跳数（1-5，默认 3）
     * @return 路径列表
     */
    public List<GraphPath> findPaths(Integer sourceId, Integer targetId, int maxHops) {
        List<GraphPath> paths = graphRepository.findPaths(sourceId, targetId, maxHops);

        // 清除向量字段，减少网络传输开销
        for (GraphPath path : paths) {
            if (path.getSteps() != null) {
                for (PathStep step : path.getSteps()) {
                    if (step.getSourceEntity() != null) {
                        step.getSourceEntity().setDescriptionEmbedding(null);
                    }
                    if (step.getTargetEntity() != null) {
                        step.getTargetEntity().setDescriptionEmbedding(null);
                    }
                    if (step.getRelationship() != null) {
                        step.getRelationship().setDescriptionEmbedding(null);
                    }
                }
            }
        }

        return paths;
    }

    // ================================================================
    // ==================== 向量搜索 ==================================
    // ================================================================

    /**
     * 实体描述向量相似度搜索
     *
     * <p>将查询文本向量化后，在实体描述向量中搜索最相似的 topK 个实体。
     * 支持按实体类型过滤（如只搜索 Person 类型的实体）。
     * 结果中向量字段已清除。
     *
     * @param query 自然语言查询文本
     * @param type  实体类型过滤（null 表示不过滤，搜索全部类型）
     * @param limit 返回数量上限（默认 5，建议 3~10）
     * @return 相似实体列表，按相似度降序
     */
    public List<GraphEntity> searchEntities(String query, String type, int limit) {
        if (query == null || query.trim().isEmpty()) {
            return Collections.emptyList();
        }
        if (limit <= 0) limit = 5;
        if (limit > 100) limit = 100;

        log.info("图谱实体向量搜索: query=\"{}\", type={}, limit={}",
                query.length() > 50 ? query.substring(0, 50) + "..." : query, type, limit);

        // 1. 向量化查询
        float[] queryVector = embedQuery(query);

        // 2. 联合向量检索：同时搜索 name_embedding 和 description_embedding
        //    取两者的最小距离，确保按名称搜索（如"亚瑟"）和按描述搜索都能匹配
        List<GraphEntity> entities;
        if (type != null && !type.trim().isEmpty()) {
            entities = graphRepository.searchSimilarEntitiesCombinedByType(queryVector, type.trim(), limit);
        } else {
            entities = graphRepository.searchSimilarEntitiesCombined(queryVector, limit);
        }

        // 3. 清除向量字段，减少传输开销
        for (GraphEntity entity : entities) {
            entity.setDescriptionEmbedding(null);
            entity.setNameEmbedding(null);
        }

        return entities;
    }

    /**
     * 按类型列出实体
     *
     * <p>获取指定类型的所有实体，用于 Agent 了解图谱中已有的实体信息。
     * 结果中向量字段已清除。
     *
     * @param type  实体类型（如 Person、Organization 等）
     * @param limit 返回数量上限（默认 20）
     * @return 实体列表
     */
    public List<GraphEntity> listEntitiesByType(String type, int limit) {
        if (type == null || type.trim().isEmpty()) {
            return Collections.emptyList();
        }
        if (limit <= 0) limit = 20;
        if (limit > 200) limit = 200;

        log.info("按类型列出实体: type={}, limit={}", type, limit);

        List<GraphEntity> entities = graphRepository.getGraphEntitiesByType(type.trim());

        // 限制数量
        if (entities.size() > limit) {
            entities = entities.subList(0, limit);
        }

        // 清除向量字段
        for (GraphEntity entity : entities) {
            entity.setDescriptionEmbedding(null);
            entity.setNameEmbedding(null);
        }

        return entities;
    }

    /**
     * 关系名称+描述联合向量搜索
     *
     * <p>将查询文本向量化后，同时搜索 relation_name_embedding 和
     * description_embedding，取两者的最小距离作为匹配分数。
     * 确保按关系类型名称（如"工作于"）和按描述语义都能搜索到关系。
     * 结果中向量字段已清除。
     *
     * @param query 自然语言查询文本
     * @param limit 返回数量上限（默认 5，建议 3~10）
     * @return 相似关系列表，按相似度降序
     */
    public List<GraphRelationship> searchRelationships(String query, int limit) {
        if (query == null || query.trim().isEmpty()) {
            return Collections.emptyList();
        }
        if (limit <= 0) limit = 5;
        if (limit > 100) limit = 100;

        log.info("图谱关系向量搜索: query=\"{}\", limit={}",
                query.length() > 50 ? query.substring(0, 50) + "..." : query, limit);

        // 1. 向量化查询
        float[] queryVector = embedQuery(query);

        // 2. 联合向量检索：同时搜索 relation_name_embedding 和 description_embedding
        List<GraphRelationship> relationships = graphRepository.searchSimilarRelationshipsCombined(queryVector, limit);

        // 3. 清除向量字段，减少传输开销
        for (GraphRelationship rel : relationships) {
            rel.setDescriptionEmbedding(null);
            rel.setRelationNameEmbedding(null);
            rel.setRelationNameEmbedding(null);
        }

        return relationships;
    }

    // ================================================================
    // ==================== 私有辅助方法 ==============================
    // ================================================================

    /**
     * 将查询文本转为向量
     *
     * @param query 查询文本
     * @return 浮点向量数组
     */
    private float[] embedQuery(String query) {
        CreateEmbeddingResponse response = embedModel.embedBatch(Collections.singletonList(query));
        List<Embedding> results = response.data();
        if (results.isEmpty()) {
            throw new RuntimeException("Embedding API 返回空结果");
        }
        results.sort((a, b) -> Long.compare(a.index(), b.index()));
        List<Float> vector = results.get(0).embedding();
        float[] array = new float[vector.size()];
        for (int i = 0; i < vector.size(); i++) {
            array[i] = vector.get(i);
        }
        return array;
    }

    /**
     * 分页结果封装类
     *
     * @param <T> 数据项类型
     */
    @Data
    @Accessors(chain = true)
    public static class PageResult<T> {
        /** 当前页码 */
        private int page;
        /** 每页大小 */
        private int size;
        /** 总记录数 */
        private int total;
        /** 数据列表 */
        private List<T> data;
    }
}