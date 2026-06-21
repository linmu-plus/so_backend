package com.linmu.so_backend.service.tools;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 图谱路径查找工具定义类
 *
 * <p>用于 OpenAI Function Calling，定义了 "FindGraphPaths" 工具。
 * 使用递归 CTE 查找两个实体之间的所有路径，支持指定最大跳数。
 *
 * <p>工具名称：FindGraphPaths
 *
 * <p>使用场景：
 * <ul>
 *   <li>关系推理："张三和李四之间有什么关系？"</li>
 *   <li>间接关联分析："A公司和B公司有什么联系？"</li>
 *   <li>多跳推理："这个事件和那个组织有什么关联？"</li>
 * </ul>
 *
 * @see com.linmu.so_backend.service.GraphQueryService
 */
@JsonClassDescription(
        "在知识图谱中查找两个实体之间的所有路径。"
        + "使用递归图遍历算法，返回从起始实体到目标实体的完整路径序列。"
        + "每条路径包含每一步的源实体、关系和目标实体。"
        + "适用于：关系推理、间接关联分析、多跳推理。"
)
public class FindGraphPaths {

    /**
     * 起始实体 ID
     */
    @JsonPropertyDescription("起始实体 ID")
    public Integer sourceId;

    /**
     * 目标实体 ID
     */
    @JsonPropertyDescription("目标实体 ID")
    public Integer targetId;

    /**
     * 最大跳数
     *
     * <p>限制路径搜索的最大深度，默认 3，范围 1~5。
     * 跳数越大，搜索范围越广，但查询耗时也越长。
     */
    @JsonPropertyDescription("最大跳数，默认3，范围1~5")
    public Integer maxHops;

    /** 默认构造函数（SDK 解析 JSON 参数时需要） */
    public FindGraphPaths() {}
}