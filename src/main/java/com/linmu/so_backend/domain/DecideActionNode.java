package com.linmu.so_backend.domain;

import com.linmu.so_backend.domain.pocketflow.Node;
import com.linmu.so_backend.domain.pocketflow.SharedStore;
import com.openai.client.OpenAIClient;
import com.openai.models.chat.completions.ChatCompletion;
import com.openai.models.chat.completions.ChatCompletionCreateParams;
import com.openai.models.chat.completions.ChatCompletionMessage;

/**
 * 决策节点：调用 LLM，判断是使用工具还是直接回答
 *
 * <p>这是 Agent 循环的核心节点，负责与 LLM 交互并决定下一步动作：
 * <ul>
 *   <li>当 LLM 返回工具调用请求时 → 返回 action "tool"，流程转向 ExecuteToolNode</li>
 *   <li>当 LLM 返回纯文本回答时 → 返回 action "answer"，流程结束</li>
 * </ul>
 *
 * <p>三阶段执行流程：
 * <pre>
 * prep: 从 SharedStore 读取对话参数构建器（ChatCompletionCreateParams.Builder）
 * exec: 调用 LLM API 获取响应消息
 * post: 检查响应中是否包含工具调用，决定下一步动作
 * </pre>
 *
 * <p>SharedStore 交互：
 * <table border="1">
 *   <tr><th>键</th><th>读/写</th><th>类型</th><th>说明</th></tr>
 *   <tr><td>params_builder</td><td>读+写</td><td>ChatCompletionCreateParams.Builder</td><td>对话参数构建器</td></tr>
 *   <tr><td>pending_tool_calls</td><td>写</td><td>List&lt;ChatCompletionMessageToolCall&gt;</td><td>待执行的工具调用列表</td></tr>
 *   <tr><td>tool_call_count</td><td>读+写</td><td>Integer</td><td>已执行的工具调用轮次</td></tr>
 *   <tr><td>answer</td><td>写</td><td>String</td><td>最终回答</td></tr>
 * </table>
 *
 * <p>重要约束：
 * <ul>
 *   <li>必须提供无参构造器，供 Flow 的 shallowCopy() 机制使用</li>
 *   <li>client 和 modelName 字段不能声明为 final，否则 shallowCopy 无法拷贝</li>
 *   <li>maxToolRounds 用于防止无限循环，超过最大轮次后强制返回 answer</li>
 * </ul>
 *
 * @see ExecuteToolNode
 * @see com.linmu.so_backend.pocketflow_example.AgentLoop
 */
public class DecideActionNode extends Node<ChatCompletionCreateParams.Builder, ChatCompletionMessage, String> {

    /**
     * OpenAI 客户端
     * 注意：不能声明为 final，否则 shallowCopy 无法拷贝该字段
     */
    private OpenAIClient client;

    /**
     * 模型名称
     * 注意：不能声明为 final，否则 shallowCopy 无法拷贝该字段
     */
    private String modelName;

    /**
     * 最大工具调用轮次
     * 防止 LLM 反复调用工具而不给出最终回答，导致无限循环
     */
    private int maxToolRounds;

    /**
     * 无参构造器，供 shallowCopy() 使用
     * Flow 每次执行节点前都会通过反射调用无参构造器创建节点副本
     */
    public DecideActionNode() {
        super();
    }

    /**
     * 带参构造器，初始化决策节点
     *
     * @param client        OpenAI 客户端，用于调用 LLM API
     * @param modelName     模型名称，如 "deepseek-v4-flash"
     * @param maxToolRounds 最大工具调用轮次，建议 3-10
     */
    public DecideActionNode(OpenAIClient client, String modelName, int maxToolRounds) {
        super();
        this.client = client;
        this.modelName = modelName;
        this.maxToolRounds = maxToolRounds;
    }

    /**
     * 准备阶段：从 SharedStore 读取对话参数构建器
     *
     * <p>对话参数构建器维护了完整的对话历史（用户消息、助手消息、工具消息），
     * 每次调用 LLM 时都会基于该构建器创建请求参数。
     *
     * @param shared 共享存储，包含 "params_builder" 键
     * @return 对话参数构建器
     */
    @Override
    protected ChatCompletionCreateParams.Builder prep(SharedStore shared) {
        return (ChatCompletionCreateParams.Builder) shared.get("params_builder");
    }

    /**
     * 执行阶段：调用 LLM API 获取响应
     *
     * <p>基于当前对话历史构建请求参数，调用 LLM 获取响应消息。
     * LLM 会根据对话内容和工具定义决定：
     * <ul>
     *   <li>需要调用工具 → 返回包含 toolCalls 的消息</li>
     *   <li>直接回答 → 返回包含 content 的消息</li>
     * </ul>
     *
     * @param builder 对话参数构建器，包含完整的对话历史和工具定义
     * @return LLM 的响应消息
     * @throws RuntimeException 如果 LLM 未返回有效响应
     */
    @Override
    protected ChatCompletionMessage exec(ChatCompletionCreateParams.Builder builder) {
        try {
            /* 构建请求参数：设置模型名称并构建 */
            ChatCompletionCreateParams params = builder.model(modelName).build();

            /* 调用 LLM API */
            ChatCompletion completion = client.chat().completions().create(params);

            /* 提取第一条响应消息 */
            return completion.choices().stream()
                    .findFirst()
                    .map(choice -> choice.message())
                    .orElseThrow(() -> new RuntimeException("LLM 未返回有效响应"));
        } catch (Exception e) {
            /* BaseNode.exec() 不声明 throws Exception，需包装为 RuntimeException */
            throw new RuntimeException("调用 LLM API 失败: " + e.getMessage(), e);
        }
    }

    /**
     * 后处理阶段：检查 LLM 响应，决定下一步动作
     *
     * <p>处理逻辑：
     * <ol>
     *   <li>将助手消息添加到对话历史（确保下一轮 LLM 能看到本次回复）</li>
     *   <li>检查是否超过最大工具调用轮次</li>
     *   <li>检查响应中是否包含工具调用请求</li>
     *   <li>根据检查结果返回对应的 action</li>
     * </ol>
     *
     * <p>Action 返回值：
     * <table border="1">
     *   <tr><th>Action</th><th>含义</th><th>流向</th></tr>
     *   <tr><td>"tool"</td><td>LLM 请求调用工具</td><td>→ ExecuteToolNode</td></tr>
     *   <tr><td>"answer"</td><td>LLM 直接给出回答</td><td>→ 流程结束</td></tr>
     * </table>
     *
     * @param shared  共享存储
     * @param prepRes 对话参数构建器（prep 阶段返回值）
     * @param execRes LLM 响应消息（exec 阶段返回值）
     * @return action 字符串："tool" 或 "answer"
     */
    @Override
    protected String post(SharedStore shared, ChatCompletionCreateParams.Builder prepRes,
                          ChatCompletionMessage execRes) {
        /* 将助手消息添加到对话历史 */
        ChatCompletionCreateParams.Builder builder =
                (ChatCompletionCreateParams.Builder) shared.get("params_builder");
        builder.addMessage(execRes);

        /* 读取当前工具调用轮次 */
        int toolCallCount = shared.containsKey("tool_call_count")
                ? (Integer) shared.get("tool_call_count") : 0;

        /* 检查 LLM 响应中是否包含工具调用请求 */
        var toolCallsOpt = execRes.toolCalls();

        if (toolCallsOpt.isPresent() && !toolCallsOpt.get().isEmpty() && toolCallCount < maxToolRounds) {
            /*
             * LLM 请求调用工具，且未超过最大轮次：
             * 1. 将待执行的工具调用列表存入 SharedStore
             * 2. 递增工具调用轮次计数
             * 3. 返回 "tool" action，流程转向 ExecuteToolNode
             */
            shared.put("pending_tool_calls", toolCallsOpt.get());
            shared.put("tool_call_count", toolCallCount + 1);

            /* 收集工具调用信息到历史记录 */
            @SuppressWarnings("unchecked")
            java.util.List<java.util.Map<String, Object>> toolCallHistory =
                    shared.containsKey("tool_call_history")
                            ? (java.util.List<java.util.Map<String, Object>>) shared.get("tool_call_history")
                            : new java.util.ArrayList<>();

            int currentRound = toolCallCount + 1;
            for (var tc : toolCallsOpt.get()) {
                var fn = tc.asFunction().function();
                toolCallHistory.add(java.util.Map.of(
                        "id", tc.asFunction().id(),
                        "name", fn.name(),
                        "arguments", fn.arguments(),
                        "round", currentRound
                ));
            }
            shared.put("tool_call_history", toolCallHistory);

            /* 打印决策信息 */
            System.out.println("  [Decide] LLM 请求调用 "
                    + toolCallsOpt.get().size() + " 个工具（第 " + (toolCallCount + 1) + " 轮）");

            return "tool";
        }

        /*
         * 以下两种情况直接返回 "answer"：
         * 1. LLM 没有请求调用工具 → 直接给出了文本回答
         * 2. 工具调用轮次已达上限 → 强制提取当前内容作为回答
         */
        String answer = execRes.content().orElse("未获取到有效回答");
        shared.put("answer", answer);

        if (toolCallCount >= maxToolRounds && toolCallsOpt.isPresent() && !toolCallsOpt.get().isEmpty()) {
            System.out.println("  [Decide] 工具调用轮次已达上限（" + maxToolRounds + "），强制返回当前回答");
        } else {
            System.out.println("  [Decide] LLM 直接给出回答");
        }

        return "answer";
    }
}
