package com.linmu.so_backend.repository.model;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 消息实体类，对应 messages 表
 *
 * <p>消息是对话的基本单位。一个 turn 可包含多条消息（如完整的 tool 调用链路）。
 */
@Data
@Accessors(chain = true)
public class Message {
    /**
     * 消息唯一标识（自增主键）
     */
    private Integer id;

    /**
     * 所属 turn id
     */
    private Integer turnId;

    /**
     * 消息角色：user / assistant / tool / system
     */
    private String role;

    /**
     * 文本内容
     */
    private String content;

    /**
     * 思维链内容（推理模型专用，如 o1 / DeepSeek-R1）
     */
    private String reasoningContent;

    /**
     * 工具名称（assistant 调用工具时填写）
     */
    private String toolName;

    /**
     * 工具调用 id（tool 角色必填，其他角色必为 NULL）
     */
    private String toolCallId;

    /**
     * 助手消息的工具调用列表（JSON 数组格式，仅 assistant 角色使用）
     *
     * <p>格式示例：
     * <pre>
     * [{"id":"call_xxx","name":"GetWeather","arguments":"{\"city\":\"北京\"}"}]
     * </pre>
     *
     * <p>用于在加载对话历史时重建完整的 ChatCompletionAssistantMessageParam，
     * 使 LLM 能正确理解之前的工具调用上下文。
     */
    private String toolCallsJson;

    /**
     * turn 内消息顺序（同一 turn 内从 0 开始）
     */
    private Integer turnSequence;

    /**
     * 输入 token 数
     */
    private Integer promptTokens;

    /**
     * 输出 token 数
     */
    private Integer completionTokens;

    /**
     * 使用的模型名称
     */
    private String modelName;

    /**
     * 创建时间（毫秒时间戳）
     */
    private Long createdAt;
}
