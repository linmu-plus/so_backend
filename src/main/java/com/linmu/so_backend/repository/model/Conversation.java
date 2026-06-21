package com.linmu.so_backend.repository.model;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 会话实体类，对应 conversations 表
 *
 * <p>表示一段完整的对话上下文。一个会话包含多个 turn（对话节点），
 * 构成树形结构。支持 LLM 风格的"重新生成"功能。
 */
@Data
@Accessors(chain = true)
public class Conversation {
    /**
     * 会话唯一标识（自增主键）
     */
    private Integer id;

    /**
     * 当前激活的叶子节点 turn id
     *
     * <p>新消息会添加到这个 turn 之后，作为它的子节点。
     * 维护由应用层完成（参见 ConversationRepository.saveTurn）。
     */
    private Integer currentLeafTurnId;

    /**
     * 会话标题
     */
    private String title;

    /**
     * 会话所属用户 id（预留多用户支持）
     */
    private String ownerId;

    /**
     * 元数据 JSON 字符串（模型、温度等配置）
     */
    private String metadata;

    /**
     * 创建时间（毫秒时间戳）
     */
    private Long createdAt;

    /**
     * 最后更新时间（毫秒时间戳）
     */
    private Long updatedAt;
}
