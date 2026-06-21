package com.linmu.so_backend.repository.model;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 记忆快照实体类，对应 memory_snapshots 表
 *
 * <p>用于长对话的上下文压缩。当上下文超过 LLM 窗口时，
 * 将早期对话压缩为摘要保存，避免 LLM 遗忘历史。
 */
@Data
@Accessors(chain = true)
public class MemorySnapshot {
    /**
     * 快照唯一标识（自增主键）
     */
    private Integer id;

    /**
     * 所属会话 id
     */
    private Integer conversationId;

    /**
     * 快照对应的 turn id（通常是压缩起点对应的 turn）
     */
    private Integer upToTurnId;

    /**
     * 压缩后的摘要内容
     */
    private String snapshotContent;

    /**
     * 原始消息 token 总数
     */
    private Integer originalTokenCount;

    /**
     * 压缩后 token 总数
     */
    private Integer compressedTokenCount;

    /**
     * 使用的压缩模型
     */
    private String compressionModel;

    /**
     * 创建时间（毫秒时间戳）
     */
    private Long createdAt;
}
