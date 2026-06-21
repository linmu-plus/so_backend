package com.linmu.so_backend.repository.model;

import lombok.Data;
import lombok.experimental.Accessors;

import java.util.List;

/**
 * 邻接查询结果
 *
 * <p>以某个实体为中心，返回其所有相邻节点及连接关系。
 */
@Data
@Accessors(chain = true)
public class NeighborResult {

    /** 中心实体 */
    private GraphEntity center;

    /** 相邻节点列表（含关系信息） */
    private List<NeighborInfo> neighbors;
}