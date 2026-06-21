package com.linmu.so_backend.repository.model;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 邻接节点信息
 *
 * <p>描述一个实体与中心实体的相邻关系，包含相邻实体、连接关系和方向。
 */
@Data
@Accessors(chain = true)
public class NeighborInfo {

    /** 相邻实体 */
    private GraphEntity neighbor;

    /** 连接关系 */
    private GraphRelationship relationship;

    /** 方向：outgoing（中心→邻居）或 incoming（邻居→中心） */
    private String direction;
}