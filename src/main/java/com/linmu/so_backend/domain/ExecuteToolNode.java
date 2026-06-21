package com.linmu.so_backend.domain;

import com.linmu.so_backend.domain.pocketflow.Node;
import com.linmu.so_backend.domain.pocketflow.SharedStore;
import com.linmu.so_backend.service.tools.Calculator;
import com.linmu.so_backend.service.tools.GetLocation;
import com.linmu.so_backend.service.tools.GetTime;
import com.linmu.so_backend.service.tools.GetWeather;
import com.openai.models.chat.completions.ChatCompletionCreateParams;
import com.openai.models.chat.completions.ChatCompletionMessageFunctionToolCall;
import com.openai.models.chat.completions.ChatCompletionMessageToolCall;
import com.openai.models.chat.completions.ChatCompletionToolMessageParam;

import java.util.ArrayList;
import java.util.List;

/**
 * 工具执行节点：执行 LLM 请求的工具调用，将结果添加到对话历史
 *
 * <p>当 DecideActionNode 判断 LLM 需要调用工具时，流程转向本节点。
 * 本节点负责：
 * <ol>
 *   <li>从 SharedStore 读取待执行的工具调用列表</li>
 *   <li>逐一执行每个工具调用</li>
 *   <li>将工具执行结果作为 ToolMessage 添加到对话历史</li>
 *   <li>返回 "decide" action，流程循环回 DecideActionNode</li>
 * </ol>
 *
 * <p>三阶段执行流程：
 * <pre>
 * prep: 从 SharedStore 读取待执行的工具调用列表
 * exec: 逐一执行每个工具，收集执行结果
 * post: 将工具结果添加到对话历史，返回 "decide" 以循环回决策节点
 * </pre>
 *
 * <p>支持的工具：
 * <table border="1">
 *   <tr><th>工具名</th><th>描述</th><th>参数</th></tr>
 *   <tr><td>GetWeather</td><td>获取城市天气</td><td>city: 城市名称</td></tr>
 *   <tr><td>Calculator</td><td>数学计算</td><td>operand1, operand2, operator</td></tr>
 *   <tr><td>GetTime</td><td>获取当前时间</td><td>timezone: 时区标识</td></tr>
 * </table>
 *
 * <p>SharedStore 交互：
 * <table border="1">
 *   <tr><th>键</th><th>读/写</th><th>类型</th><th>说明</th></tr>
 *   <tr><td>pending_tool_calls</td><td>读</td><td>List&lt;ChatCompletionMessageToolCall&gt;</td><td>待执行的工具调用列表</td></tr>
 *   <tr><td>params_builder</td><td>读+写</td><td>ChatCompletionCreateParams.Builder</td><td>对话参数构建器</td></tr>
 * </table>
 *
 * @see DecideActionNode
 * @see com.linmu.so_backend.pocketflow_example.AgentLoop
 */
public class ExecuteToolNode extends Node<List<ChatCompletionMessageToolCall>, List<String>, String> {

    /**
     * 无参构造器，供 shallowCopy() 使用
     */
    public ExecuteToolNode() {
        super();
    }

    /**
     * 准备阶段：从 SharedStore 读取待执行的工具调用列表
     *
     * <p>该列表由 DecideActionNode 在 post 阶段写入 SharedStore，
     * 包含 LLM 请求调用的所有工具及其参数。
     *
     * @param shared 共享存储，包含 "pending_tool_calls" 键
     * @return 待执行的工具调用列表
     */
    @Override
    @SuppressWarnings("unchecked")
    protected List<ChatCompletionMessageToolCall> prep(SharedStore shared) {
        return (List<ChatCompletionMessageToolCall>) shared.get("pending_tool_calls");
    }

    /**
     * 执行阶段：逐一执行每个工具调用，收集执行结果
     *
     * <p>遍历工具调用列表，对每个工具调用：
     * <ol>
     *   <li>提取函数工具调用信息（id、name、arguments）</li>
     *   <li>根据函数名称分发到对应的工具执行逻辑</li>
     *   <li>收集执行结果</li>
     * </ol>
     *
     * <p>SDK 提供的 function.arguments(Class&lt;T&gt;) 方法会自动将
     * 模型返回的 JSON 参数字符串反序列化为对应的 Java 对象实例。
     *
     * @param toolCalls 待执行的工具调用列表
     * @return 工具执行结果列表，与 toolCalls 一一对应
     */
    @Override
    protected List<String> exec(List<ChatCompletionMessageToolCall> toolCalls) {
        List<String> results = new ArrayList<>();

        for (ChatCompletionMessageToolCall toolCall : toolCalls) {
            /*
             * ChatCompletionMessageToolCall 是联合类型（Union Type），
             * 通过 asFunction() 获取 ChatCompletionMessageFunctionToolCall，
             * 其中包含：
             * - id(): 工具调用的唯一标识，用于匹配工具结果
             * - function(): Function 对象，包含 name() 和 arguments()
             */
            ChatCompletionMessageFunctionToolCall fnToolCall = toolCall.asFunction();
            ChatCompletionMessageFunctionToolCall.Function fn = fnToolCall.function();

            /* 执行工具函数并收集结果 */
            String result = executeFunction(fn);
            results.add(result);

            /* 打印工具调用和执行结果 */
            System.out.println("  [Tool Call] " + fn.name() + "(" + fn.arguments() + ")");
            System.out.println("  [Result]    " + result);
        }

        return results;
    }

    /**
     * 后处理阶段：将工具执行结果添加到对话历史
     *
     * <p>对每个工具调用结果，构建 ChatCompletionToolMessageParam 并添加到对话构建器：
     * <ul>
     *   <li>toolCallId: 必须与模型请求的 fnToolCall.id() 匹配</li>
     *   <li>contentAsJson: 将结果字符串转换为 JSON 格式</li>
     * </ul>
     *
     * <p>返回 "decide" action，使流程循环回 DecideActionNode，
     * 让 LLM 根据工具结果决定下一步动作（继续调用工具或给出最终回答）。
     *
     * @param shared  共享存储
     * @param prepRes 待执行的工具调用列表（prep 阶段返回值）
     * @param execRes 工具执行结果列表（exec 阶段返回值）
     * @return "decide" action，流程循环回 DecideActionNode
     */
    @Override
    protected String post(SharedStore shared, List<ChatCompletionMessageToolCall> prepRes,
                          List<String> execRes) {
        /* 获取对话参数构建器 */
        ChatCompletionCreateParams.Builder builder =
                (ChatCompletionCreateParams.Builder) shared.get("params_builder");

        /* 获取当前工具调用轮次 */
        int toolCallCount = shared.containsKey("tool_call_count")
                ? (Integer) shared.get("tool_call_count") : 0;

        /*
         * 将每个工具执行结果作为 ToolMessage 添加到对话历史：
         * LLM 在下一轮调用时能看到工具的执行结果，
         * 并据此生成最终回答或决定是否需要更多工具调用。
         */
        for (int i = 0; i < prepRes.size(); i++) {
            ChatCompletionMessageFunctionToolCall fnToolCall = prepRes.get(i).asFunction();

            builder.addMessage(ChatCompletionToolMessageParam.builder()
                    .toolCallId(fnToolCall.id())
                    .contentAsJson(execRes.get(i))
                    .build());

            /* 收集工具执行结果到历史记录 */
            @SuppressWarnings("unchecked")
            java.util.List<java.util.Map<String, Object>> toolResultHistory =
                    shared.containsKey("tool_result_history")
                            ? (java.util.List<java.util.Map<String, Object>>) shared.get("tool_result_history")
                            : new java.util.ArrayList<>();

            toolResultHistory.add(java.util.Map.of(
                    "toolCallId", fnToolCall.id(),
                    "name", fnToolCall.function().name(),
                    "result", execRes.get(i),
                    "round", toolCallCount
            ));
            shared.put("tool_result_history", toolResultHistory);
        }

        /* 返回 "decide"，流程循环回 DecideActionNode */
        return "decide";
    }

    /**
     * 根据函数名称执行对应的工具
     *
     * <p>使用 SDK 提供的 function.arguments(Class&lt;T&gt;) 方法，
     * 自动将模型返回的 JSON 参数字符串反序列化为对应的 Java 对象实例。
     *
     * <p>示例：
     * <pre>
     * 模型返回: {"name": "GetWeather", "arguments": "{\"city\": \"北京\"}"}
     * 调用: function.arguments(GetWeather.class)
     * 结果: GetWeather 对象，city 字段被自动设置为 "北京"
     * 执行: weather.execute() → "晴天，25°C，湿度45%，北风3级"
     * </pre>
     *
     * @param function 模型请求调用的函数信息（ChatCompletionMessageFunctionToolCall.Function）
     * @return 工具执行结果字符串
     * @throws IllegalArgumentException 如果函数名称未知
     */
    private static String executeFunction(ChatCompletionMessageFunctionToolCall.Function function) {
        switch (function.name()) {
            /* 获取天气：将 {"city": "北京"} 解析为 GetWeather 对象 */
            case "GetWeather":
                GetWeather weather = function.arguments(GetWeather.class);
                return weather.execute();

            /* 数学计算：将 {"operand1": 123, "operand2": 456, "operator": "multiply"} 解析为 Calculator 对象 */
            case "Calculator":
                Calculator calculator = function.arguments(Calculator.class);
                return calculator.execute();

            /* 获取时间：将 {"timezone": "America/New_York"} 解析为 GetTime 对象 */
            case "GetTime":
                GetTime getTime = function.arguments(GetTime.class);
                return getTime.execute();

            /* 获取位置：无参数工具 */
            case "GetLocation":
                GetLocation location = function.arguments(GetLocation.class);
                return location.execute();

            default:
                throw new IllegalArgumentException("未知工具: " + function.name());
        }
    }
}
