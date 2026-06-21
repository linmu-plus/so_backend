package com.linmu.so_backend.service.tools;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 图谱关系搜索工具定义类
 *
 * <p>用于 OpenAI Function Calling，定义了 "SearchGraphRelations" 工具。
 * 将查询文本向量化后，同时搜索关系类型名称向量和关系描述向量，
 * 返回语义最相近的关系列表。
 *
 * <p>工具名称：SearchGraphRelations
 *
 * <p>使用场景：
 * <ul>
 *   <li>查找特定类型的关系："图谱中有哪些工作关系？"</li>
 *   <li>按关系语义搜索："查找表示雇佣关系的信息"</li>
 *   <li>发现实体间的关联类型："A和B之间有什么联系？"</li>
 * </ul>
 *
 * <p>搜索策略：
 * 同时搜索 relation_name_embedding（关系类型名称向量）和
 * description_embedding（关系描述向量），取两者的最小距离，
 * 确保按名称和按描述语义都能搜索到。
 *
 * @see com.linmu.so_backend.service.GraphQueryService
 */
@JsonClassDescription(
        "在知识图谱中搜索与查询文本语义最相近的关系。"
        + "同时搜索关系类型名称和关系描述，返回最相关的关系及其实体信息。"
        + "适用于：查找特定类型的关系、发现实体间的关联语义、按关系名称搜索。"
        + "示例查询：'工作于'、'位于'、'雇佣关系'、'合作'等。"
)
public class SearchGraphRelations {

    /**
     * 查询文本
     *
     * <p>用自然语言描述要搜索的关系类型或语义。
     * 系统会将此文本向量化，在关系名称向量和描述向量中执行联合相似度检索。
     *
     * <p>示例：
     * <ul>
     *   <li>"工作于"（匹配 WORKS_AT 类型的关系）</li>
     *   <li>"位于"（匹配 LOCATED_IN 类型的关系）</li>
     *   <li>"合作关系"（匹配描述中有"合作"语义的关系）</li>
     *   <li>"雇佣关系"（匹配描述中有"雇佣"语义的关系）</li>
     * </ul>
     */
    @JsonPropertyDescription("查询文本，用自然语言描述要搜索的关系类型或语义")
    public String query;

    /**
     * 返回数量上限
     *
     * <p>默认 5，建议 3~10。
     */
    @JsonPropertyDescription("返回结果数量，默认5，建议3~10")
    public Integer limit;

    /** 默认构造函数（SDK 解析 JSON 参数时需要） */
    public SearchGraphRelations() {}
}