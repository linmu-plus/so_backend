package com.linmu.so_backend.controller.dto;

import lombok.Data;

/**
 * Agent 对话请求 DTO
 *
 * <p>用于发起一次 Agent 对话，支持新建会话或继续已有会话。
 * 通过 SSE（Server-Sent Events）流式返回 LLM 的响应。
 *
 * <p>使用示例：
 * <pre>
 * // 新建会话
 * {"message": "北京今天天气怎么样？"}
 *
 * // 继续已有会话（在末尾追加）
 * {"message": "那上海呢？", "conversationId": 1}
 *
 * // 从指定轮次继续（创建分支）
 * {"message": "换个角度思考", "conversationId": 1, "parentTurnId": 3}
 *
 * // 开启思考模式
 * {"message": "解这道数学题", "thinkingMode": true, "reasoningEffort": "max"}
 *
 * // 自定义模型和系统提示词
 * {"message": "帮我算一下", "model": "deepseek-v4-flash", "systemPrompt": "你是一个数学助手"}
 * </pre>
 */
@Data
public class ChatRequest {

    /**
     * 用户消息内容（必填）
     */
    private String message;

    /**
     * 会话 ID（可选）
     *
     * <p>为空时创建新会话，非空时在已有会话中追加消息。
     */
    private Integer conversationId;

    /**
     * 父轮次 ID（可选，仅在指定 conversationId 时生效）
     *
     * <p>指定从哪个 turn 继续对话（即新 turn 的父节点）：
     * <ul>
     *   <li>为空时：在会话的当前叶子节点（current_leaf_turn_id）下追加新 turn</li>
     *   <li>非空时：在指定 turn 下创建分支（branch），新 turn 作为该 turn 的子节点</li>
     * </ul>
     *
     * <p>使用场景：
     * <ul>
     *   <li>用户回溯到某个历史轮次，重新生成回答（创建分支）</li>
     *   <li>用户在 UI 中选择某个历史节点作为起点继续对话</li>
     * </ul>
     *
     * <p>注意：parentTurnId 必须属于 conversationId 指定的会话。
     */
    private Integer parentTurnId;

    /**
     * 模型名称（可选）
     *
     * <p>为空时使用配置文件中的默认模型（LLM_MODEL_NAME）。
     */
    private String model;

    /**
     * 系统提示词（可选）
     *
     * <p>仅在新建会话时生效，用于自定义 Agent 的行为和角色。
     * 为空时使用默认系统提示词。
     */
    private String systemPrompt;

    /**
     * 用户 ID（可选）
     *
     * <p>用于多用户场景，预留字段。
     */
    private String ownerId;

    /**
     * 最大工具调用轮次（可选，默认 5）
     *
     * <p>防止 LLM 无限循环调用工具。
     * 超过此轮次后，Agent 会强制返回当前回答。
     */
    private Integer maxToolRounds;

    /**
     * 思考模式开关（可选，默认 false）
     *
     * <p>开启后，LLM 会在输出最终回答之前先输出思维链内容（reasoning_content），
     * 提升复杂推理任务的准确性。适用于 DeepSeek-R1 / DeepSeek-V4 等推理模型。
     *
     * <p>开启思考模式时：
     * <ul>
     *   <li>请求参数会添加 {@code reasoning_effort} 和 {@code thinking: {type: "enabled"}}</li>
     *   <li>流式响应会额外推送 {@code reasoning_delta} 事件（思维链片段）</li>
     *   <li>思维链内容会持久化到 messages 表的 {@code reasoning_content} 字段</li>
     * </ul>
     */
    private Boolean thinkingMode;

    /**
     * 思考强度（可选，默认 "high"）
     *
     * <p>仅在 {@code thinkingMode=true} 时生效。控制推理模型的思考深度：
     * <ul>
     *   <li>{@code "high"} - 标准思考深度，适合大多数场景</li>
     *   <li>{@code "max"} - 最大思考深度，适合复杂推理任务</li>
     * </ul>
     *
     * <p>注意：DeepSeek 的 {@code "low"} 和 {@code "medium"} 会映射为 {@code "high"}，
     * {@code "xhigh"} 会映射为 {@code "max"}。
     */
    private String reasoningEffort;

    /**
     * 调试开关（可选，默认 false）
     *
     * <p>开启后，在调用 LLM 之前会先通过 SSE 推送构建好的消息上下文，
     * 包括系统提示词、历史消息（含角色和内容）以及当前用户消息。
     *
     * <p>调试上下文事件：
     * <pre>
     * event: debug_context
     * data: {
     *     "mode": "ancestor_chain",
     *     "conversationId": 1,
     *     "parentTurnId": 3,
     *     "messageCount": 8,
     *     "messages": [
     *         {"role":"system","content":"你是一个..."},
     *         {"role":"user","content":"你好"},
     *         {"role":"assistant","content":"你好！"},
     *         ...
     *     ]
     * }
     * </pre>
     *
     * <p>用于诊断上下文构建是否正确，特别是：
     * <ul>
     *   <li>从指定 turn 分支时，是否只加载了祖先链消息</li>
     *   <li>末尾追加时，是否加载了正确的分支消息</li>
     *   <li>系统提示词是否正确</li>
     * </ul>
     */
    private Boolean debug;
}
