package com.linmu.so_backend.repository.model;

import lombok.Data;
import lombok.experimental.Accessors;

import java.util.List;

/**
 * 图谱路径
 *
 * <p>描述两个实体之间的路径，由一系列步骤组成。
 * 每条路径对应递归 CTE 查询结果中的一行。
 */
@Data
@Accessors(chain = true)
public class GraphPath {

    /** 路径 ID（区分同一查询中的多条路径） */
    private Integer pathId;

    /** 路径跳数 */
    private Integer hopCount;

    /** 路径中的步骤列表（按顺序排列） */
    private List<PathStep> steps;
}