package com.linmu.so_backend.repository.model;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 对话节点实体类，对应 turns 表
 *
 * <p>对话树的一个节点，一个 turn 可包含多条消息（user→assistant→tool→assistant）。
 * 支持 LLM 风格的"分支对话"：同一父节点可有多个子节点（不同回答路径）。
 */
@Data
@Accessors(chain = true)
public class Turn {
    /**
     * 节点唯一标识（自增主键）
     */
    private Integer id;

    /**
     * 所属会话 id
     */
    private Integer conversationId;

    /**
     * 父节点 id（NULL 表示根节点）
     */
    private Integer parentTurnId;

    /**
     * 兄弟节点序号（同一父节点下从 0 开始，0=第一个分支）
     */
    private Integer branchIndex;

    /**
     * 树深度（根节点 = 0）
     */
    private Integer depth;

    /**
     * 轮次摘要（LLM 生成的简短描述）
     */
    private String summary;

    /**
     * 创建时间（毫秒时间戳）
     */
    private Long createdAt;
}
