package com.linmu.so_backend.repository.model;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 图谱关系实体类（边），对应 graph_relationships 表
 *
 * <p>描述两个实体之间的关系。
 * description_embedding 用于模糊搜索相似关系（向量检索）。
 * relation_name_embedding 用于按关系类型名称搜索（解决描述中不包含关系类型名时的搜索遗漏问题）。
 */
@Data
@Accessors(chain = true)
public class GraphRelationship {

    /**
     * 关系唯一标识（自增主键）
     */
    private Integer id;

    /**
     * 主体实体 ID（源节点）
     */
    private Integer subjectId;

    /**
     * 客体实体 ID（目标节点）
     */
    private Integer objectId;

    /**
     * 关系类型（WORKS_AT, LOCATED_IN, PART_OF, RELATED_TO 等）
     */
    private String relationType;

    /**
     * 关系描述（由 LLM 抽取生成）
     */
    private String description;

    /**
     * 描述文本的向量（1024 维），用于模糊搜索相似关系
     */
    private float[] descriptionEmbedding;

    /**
     * 关系类型名称的向量（1024 维），用于按名称搜索关系
     *
     * <p>解决描述中不包含关系类型名时的搜索遗漏问题。
     * 例如：搜索"工作于"可匹配到 relation_type 为 WORKS_AT 的关系，
     * 即使该关系的描述中没有出现"工作于"一词。
     */
    private float[] relationNameEmbedding;

    /**
     * 来源文档 ID
     */
    private Integer sourceDocId;

    /**
     * 创建时间
     */
    private String createdAt;

    // ==================== 以下为临时字段（不持久化到数据库） ====================

    /**
     * 主体实体名称（临时字段，用于关系抽取时的名称→ID 映射）
     *
     * <p>仅在 GraphIngestService 的关系抽取阶段使用，不会持久化到数据库。
     */
    private String subjectName;

    /**
     * 客体实体名称（临时字段，用于关系抽取时的名称→ID 映射）
     *
     * <p>仅在 GraphIngestService 的关系抽取阶段使用，不会持久化到数据库。
     */
    private String objectName;
}