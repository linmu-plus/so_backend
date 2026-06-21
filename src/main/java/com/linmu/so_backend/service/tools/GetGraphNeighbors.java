package com.linmu.so_backend.service.tools;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 图谱邻接节点查询工具定义类
 *
 * <p>用于 OpenAI Function Calling，定义了 "GetGraphNeighbors" 工具。
 * 查询指定实体的一跳邻居（出边和入边），返回相邻实体及其连接关系。
 *
 * <p>工具名称：GetGraphNeighbors
 *
 * <p>使用场景：
 * <ul>
 *   <li>探索实体关系："张三和哪些人/组织有关联？"</li>
 *   <li>图谱遍历：从已知实体出发，逐步展开图结构</li>
 *   <li>上下文补充：了解某个实体的周边信息</li>
 * </ul>
 *
 * @see com.linmu.so_backend.service.GraphQueryService
 */
@JsonClassDescription(
        "查询知识图谱中指定实体的所有邻接节点（一跳邻居）。"
        + "返回与该实体直接相连的实体及其连接关系，包括出边和入边。"
        + "适用于：探索实体关系、图谱遍历、了解某实体的周边信息。"
)
public class GetGraphNeighbors {

    /**
     * 实体 ID
     *
     * <p>要查询邻接节点的中心实体 ID。
     * 可通过 SearchGraphEntities 或 ListGraphEntities 工具获取实体 ID。
     */
    @JsonPropertyDescription("中心实体 ID")
    public Integer entityId;

    /** 默认构造函数（SDK 解析 JSON 参数时需要） */
    public GetGraphNeighbors() {}
}