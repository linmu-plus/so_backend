package com.linmu.so_backend.service.tools;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 图谱实体搜索工具定义类
 *
 * <p>用于 OpenAI Function Calling，定义了 "SearchGraphEntities" 工具。
 * 该工具将查询文本向量化后，在知识图谱实体描述向量中执行相似度搜索，
 * 返回语义最相近的实体列表。
 *
 * <p>工具名称：SearchGraphEntities
 *
 * <p>使用场景：
 * <ul>
 *   <li>用户询问与某概念相关的实体："书中提到了哪些人物？"</li>
 *   <li>模糊查找实体："有没有关于人工智能的实体？"</li>
 *   <li>按类型搜索："知识图谱中有哪些组织？"</li>
 * </ul>
 *
 * @see com.linmu.so_backend.service.GraphQueryService
 */
@JsonClassDescription(
        "在知识图谱中搜索与查询文本语义最相近的实体。"
        + "将查询文本向量化后，对实体描述向量执行余弦相似度检索，返回最相关的实体。"
        + "支持按实体类型过滤（如 Person、Organization 等）。"
        + "适用于：模糊搜索实体、发现与某概念相关的实体、按类型查找实体。"
)
public class SearchGraphEntities {

    /**
     * 查询文本
     *
     * <p>用自然语言描述要搜索的实体特征或概念。
     * 系统会将此文本向量化，在实体描述中执行相似度检索。
     *
     * <p>示例：
     * <ul>
     *   <li>"人工智能相关的人物"</li>
     *   <li>"北京的科技公司"</li>
     *   <li>"软件开发方法论"</li>
     * </ul>
     */
    @JsonPropertyDescription("查询文本，用自然语言描述要搜索的实体")
    public String query;

    /**
     * 实体类型过滤
     *
     * <p>限定搜索的实体类型，传入本体类型 ID。
     * 可选值：Person、Organization、Location、Event、Concept、Artifact、NaturalObject、Organism
     * 不传或传 null 则搜索所有类型。
     */
    @JsonPropertyDescription("实体类型过滤（如 Person、Organization），不传则搜索全部类型")
    public String type;

    /**
     * 返回数量上限
     *
     * <p>默认 5，建议 3~10。
     */
    @JsonPropertyDescription("返回结果数量，默认5，建议3~10")
    public Integer limit;

    /** 默认构造函数（SDK 解析 JSON 参数时需要） */
    public SearchGraphEntities() {}
}