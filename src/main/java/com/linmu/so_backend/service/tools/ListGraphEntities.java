package com.linmu.so_backend.service.tools;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 图谱实体列表工具定义类
 *
 * <p>用于 OpenAI Function Calling，定义了 "ListGraphEntities" 工具。
 * 按实体类型列出知识图谱中已有的实体，帮助 Agent 了解图谱中存有哪些实体，
 * 为进一步的搜索或路径查询提供目标实体 ID。
 *
 * <p>工具名称：ListGraphEntities
 *
 * <p>使用场景：
 * <ul>
 *   <li>概览图谱："知识图谱中有哪些人物？"</li>
 *   <li>发现实体 ID：获取实体 ID 后再调用 GetGraphNeighbors 或 FindGraphPaths</li>
 *   <li>类型统计："图谱中记录了哪些组织？"</li>
 * </ul>
 *
 * @see com.linmu.so_backend.service.GraphQueryService
 */
@JsonClassDescription(
        "列出知识图谱中指定类型的所有实体。"
        + "用于了解图谱中已有的实体信息，获取实体 ID 以进行进一步的图查询。"
        + "当需要概览图谱内容或为其他图查询工具提供实体 ID 时使用。"
        + "可选类型：Person、Organization、Location、Event、Concept、Artifact、NaturalObject、Organism"
)
public class ListGraphEntities {

    /**
     * 实体类型
     *
     * <p>指定要列出的实体类型。
     * 可选值：Person、Organization、Location、Event、Concept、Artifact、NaturalObject、Organism
     */
    @JsonPropertyDescription("实体类型（如 Person、Organization），必填")
    public String type;

    /**
     * 返回数量上限
     *
     * <p>默认 20，最大 200。
     */
    @JsonPropertyDescription("返回数量上限，默认20，最大200")
    public Integer limit;

    /** 默认构造函数（SDK 解析 JSON 参数时需要） */
    public ListGraphEntities() {}
}