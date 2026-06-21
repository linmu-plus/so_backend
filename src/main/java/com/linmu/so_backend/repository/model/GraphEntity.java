package com.linmu.so_backend.repository.model;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 图谱实体类（顶点），对应 graph_entities 表
 *
 * <p>每个实体代表知识图谱中的一个节点。
 * description_embedding 用于模糊搜索相似实体（向量检索）。
 * name_embedding 用于按名称搜索实体（解决"亚瑟"的描述中不包含"亚瑟"的问题）。
 */
@Data
@Accessors(chain = true)
public class GraphEntity {

    /**
     * 实体唯一标识（自增主键）
     */
    private Integer id;

    /**
     * 实体名称
     */
    private String name;

    /**
     * 实体类型（PERSON, ORGANIZATION, LOCATION, CONCEPT, EVENT 等）
     */
    private String type;

    /**
     * 实体描述（由 LLM 抽取生成）
     */
    private String description;

    /**
     * 描述文本的向量（1024 维），用于模糊搜索 / 实体去重
     */
    private float[] descriptionEmbedding;

    /**
     * 实体名称的向量（1024 维），用于按名称搜索实体
     *
     * <p>解决描述中不包含名称时的搜索遗漏问题。
     * 例如：实体"亚瑟"的描述可能不包含"亚瑟"关键词，
     * 通过 name_embedding 可确保按名称搜索时能匹配到。
     */
    private float[] nameEmbedding;

    /**
     * 来源文档 ID
     */
    private Integer sourceDocId;

    /**
     * 创建时间
     */
    private String createdAt;
}