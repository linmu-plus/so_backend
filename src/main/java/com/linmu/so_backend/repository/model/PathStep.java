package com.linmu.so_backend.repository.model;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 路径中的一个步骤
 *
 * <p>描述路径中的一步：从 sourceEntity 通过 relationship 到达 targetEntity。
 */
@Data
@Accessors(chain = true)
public class PathStep {

    /** 源实体 */
    private GraphEntity sourceEntity;

    /** 关系 */
    private GraphRelationship relationship;

    /** 目标实体 */
    private GraphEntity targetEntity;
}