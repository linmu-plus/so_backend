package com.linmu.so_backend.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linmu.so_backend.ConfigLoader;
import com.linmu.so_backend.controller.dto.ChatRequest;
import com.linmu.so_backend.repository.model.Conversation;
import com.linmu.so_backend.repository.model.GraphEntity;
import com.linmu.so_backend.repository.model.GraphPath;
import com.linmu.so_backend.repository.model.GraphRelationship;
import com.linmu.so_backend.repository.model.Message;
import com.linmu.so_backend.repository.model.NeighborInfo;
import com.linmu.so_backend.repository.model.NeighborResult;
import com.linmu.so_backend.repository.model.PathStep;
import com.linmu.so_backend.repository.model.Turn;
import com.linmu.so_backend.service.tools.Calculator;
import com.linmu.so_backend.service.tools.FindGraphPaths;
import com.linmu.so_backend.service.tools.GetGraphNeighbors;
import com.linmu.so_backend.service.tools.GetLocation;
import com.linmu.so_backend.service.tools.GetTime;
import com.linmu.so_backend.service.tools.GetWeather;
import com.linmu.so_backend.service.tools.KnowledgeSearch;
import com.linmu.so_backend.service.tools.ListGraphEntities;
import com.linmu.so_backend.service.tools.SearchGraphRelations;
import com.linmu.so_backend.service.tools.SearchGraphEntities;
import com.linmu.so_backend.controller.dto.SearchHit;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.core.JsonValue;
import com.openai.models.FunctionDefinition;
import com.openai.models.FunctionParameters;
import com.openai.models.ReasoningEffort;
import com.openai.models.chat.completions.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.*;

/**
 * Agent 服务：核心流式 Agent 循环
 *
 * <p>负责编排 LLM 对话循环，支持三大核心能力：
 * <ul>
 *   <li><b>流式输出</b>：通过 SSE（Server-Sent Events）实时推送 LLM 生成的文本片段</li>
 *   <li><b>工具调用</b>：自动识别 LLM 的工具调用请求，执行工具后将结果反馈给 LLM</li>
 *   <li><b>对话记录持久化</b>：将用户消息、助手回复、工具调用/结果全部持久化到 DuckDB</li>
 * </ul>
 *
 * <p>Agent 循环流程：
 * <pre>
 * 用户消息 → 构建对话历史 → 流式调用 LLM
 *   ├─ LLM 返回文本 → 流式推送 → 持久化 → 结束
 *   └─ LLM 请求工具 → 执行工具 → 推送结果 → 继续调用 LLM（循环）
 * </pre>
 *
 * <p>SSE 事件类型：
 * <table border="1">
 *   <tr><th>事件</th><th>数据格式</th><th>说明</th></tr>
 *   <tr><td>conversation_created</td><td>{"conversationId":1}</td><td>新建会话时推送</td></tr>
 *   <tr><td>reasoning_delta</td><td>{"content":"让我想想..."}</td><td>思维链片段（思考模式）</td></tr>
 *   <tr><td>text_delta</td><td>{"content":"Hello"}</td><td>LLM 文本片段</td></tr>
 *   <tr><td>tool_call</td><td>{"id":"call_xxx","name":"GetWeather","arguments":"..."}</td><td>工具调用请求</td></tr>
 *   <tr><td>tool_result</td><td>{"id":"call_xxx","name":"GetWeather","result":"晴天"}</td><td>工具执行结果</td></tr>
 *   <tr><td>done</td><td>{"conversationId":1,"turnId":1,"totalRounds":2}</td><td>循环结束</td></tr>
 *   <tr><td>error</td><td>{"message":"..."}</td><td>错误信息</td></tr>
 * </table>
 */
@Service
public class AgentService {

    private static final Logger log = LoggerFactory.getLogger(AgentService.class);

    /** 默认系统提示词 */
    private static final String DEFAULT_SYSTEM_PROMPT =
            "你是一个智能助手，可以根据用户的需求调用工具来获取信息或执行操作。"
            + "请根据用户的问题，决定是否需要调用工具。如果需要，请调用合适的工具；"
            + "如果不需要，不要调用工具，请直接回答用户的问题。";

    /** 默认最大工具调用轮次 */
    private static final int DEFAULT_MAX_TOOL_ROUNDS = 5;

    private final OpenAIClient client;
    private final String modelName;
    private final MemoryService memoryService;
    private final ObjectMapper objectMapper;
    private final RagQueryService ragQueryService;
    private final GraphQueryService graphQueryService;

    /**
     * 构造函数，初始化 OpenAI 客户端
     *
     * @param configLoader     配置加载器，读取 LLM 相关配置
     * @param memoryService    记忆系统服务，用于对话持久化
     * @param ragQueryService  RAG 检索服务，用于知识库检索工具
     * @param graphQueryService 图谱查询服务，用于知识图谱搜索工具
     */
    @Autowired
    public AgentService(ConfigLoader configLoader, MemoryService memoryService,
                        RagQueryService ragQueryService,
                        GraphQueryService graphQueryService) {
        this.client = OpenAIOkHttpClient.builder()
                .baseUrl(configLoader.getValue("LLM_BASE_URL"))
                .apiKey(configLoader.getValue("LLM_API_KEY"))
                .build();
        this.modelName = configLoader.getValue("LLM_MODEL_NAME");
        this.memoryService = memoryService;
        this.ragQueryService = ragQueryService;
        this.graphQueryService = graphQueryService;
        this.objectMapper = new ObjectMapper();
    }

    // ============================================================
    // ==================== 核心 Agent 循环 =======================
    // ============================================================

    /**
     * 运行 Agent 循环，通过 SSE 流式输出
     *
     * <p>完整流程：
     * <ol>
     *   <li>创建或加载会话</li>
     *   <li>创建新 turn 并持久化用户消息</li>
     *   <li>从数据库加载对话历史，构建 LLM 请求参数</li>
     *   <li>流式调用 LLM，实时推送文本片段</li>
     *   <li>如果 LLM 请求工具调用，执行工具后继续循环</li>
     *   <li>LLM 给出最终回答后，持久化所有消息并发送完成事件</li>
     * </ol>
     *
     * @param request 对话请求
     * @param emitter SSE 发射器
     */
    public void runAgentLoop(ChatRequest request, SseEmitter emitter) {
        try {
            /* 1. 创建或加载会话 */
            Integer conversationId = request.getConversationId();
            boolean isNewConversation = (conversationId == null);
            if (isNewConversation) {
                conversationId = memoryService.createConversation(null, request.getOwnerId());
                emitEvent(emitter, "conversation_created",
                        Map.of("conversationId", conversationId));
            }

            /* 2. 确定上下文加载的锚点 turn（新 turn 的父节点）
             *
             * 三种情况：
             * - 新建会话：无父节点，上下文为空（只含系统提示词）
             * - 继续已有会话（parentTurnId 为空）：锚点为当前叶子节点
             * - 从指定 turn 继续（parentTurnId 非空）：锚点为指定的 turn
             *
             * 需要在创建新 turn 之前获取锚点，因为 appendTurn 会更新 current_leaf_turn_id。
             */
            Integer anchorTurnId = request.getParentTurnId();
            if (anchorTurnId == null && !isNewConversation) {
                /* 末尾追加：锚点为当前叶子节点 */
                Conversation conv = memoryService.getConversation(conversationId);
                anchorTurnId = conv != null ? conv.getCurrentLeafTurnId() : null;
            }

            /* 3. 创建新 turn 并持久化用户消息 */
            int turnId;
            if (anchorTurnId != null) {
                /* 在锚点 turn 下创建子 turn（分支或末尾追加，统一逻辑） */
                turnId = memoryService.addTurn(conversationId, anchorTurnId, request.getMessage());
                log.info("在锚点 turn 下创建子 turn: turnId={}, anchorTurnId={}, convId={}",
                        turnId, anchorTurnId, conversationId);
            } else {
                /* 新建会话：创建根 turn */
                turnId = memoryService.appendTurn(conversationId, request.getMessage());
            }
            memoryService.addUserMessage(turnId, request.getMessage());

            /* 4. 构建消息历史（从数据库加载 + 当前用户消息）
             *
             * 消息历史加载策略（统一使用祖先链）：
             * - 新建会话：只加载系统提示词
             * - 继续已有会话：只加载从根到锚点 turn 的祖先链消息
             *
             * 祖先链模式确保只加载当前分支的消息，不会混入其他分支的上下文。
             */
            List<Object> messages = new ArrayList<>();
            buildMessageHistory(messages, conversationId, request, isNewConversation, anchorTurnId);

            /* 调试模式：在调用 LLM 之前推送构建好的上下文 */
            boolean debug = request.getDebug() != null && request.getDebug();
            if (debug) {
                sendDebugContext(emitter, messages, conversationId, anchorTurnId, isNewConversation);
            }

            /* 5. Agent 循环 */
            int maxRounds = request.getMaxToolRounds() != null
                    ? request.getMaxToolRounds() : DEFAULT_MAX_TOOL_ROUNDS;
            int round = 0;

            while (round < maxRounds) {
                /* 构建 LLM 请求参数 */
                ChatCompletionCreateParams.Builder paramsBuilder = ChatCompletionCreateParams.builder()
                        .model(request.getModel() != null ? request.getModel() : modelName);

                /* 添加消息历史（支持多种消息类型） */
                for (Object msg : messages) {
                    addMessageToBuilder(paramsBuilder, msg);
                }

                /* 添加工具定义 */
                addToolDefinitions(paramsBuilder);

                /* 思考模式参数：通过 reasoningEffort 和 additionalBodyProperty 传递 */
                boolean thinkingEnabled = request.getThinkingMode() != null && request.getThinkingMode();
                if (thinkingEnabled) {
                    /* reasoning_effort：控制思考深度（high / max）
                     * DeepSeek 的 "max" 对应 SDK 的 XHIGH，"high" 对应 HIGH */
                    String effort = request.getReasoningEffort() != null
                            ? request.getReasoningEffort() : "high";
                    ReasoningEffort reasoningEffort = "max".equalsIgnoreCase(effort)
                            ? ReasoningEffort.XHIGH : ReasoningEffort.HIGH;
                    paramsBuilder.reasoningEffort(reasoningEffort);

                    /* thinking：开启思考模式（DeepSeek 专用参数，通过 additionalBodyProperty 传递） */
                    paramsBuilder.putAdditionalBodyProperty("thinking",
                            JsonValue.from(Map.of("type", "enabled")));
                }

                /* 流式调用 LLM */
                AccumulatedResponse accumulated = streamLlmResponse(paramsBuilder.build(), emitter, thinkingEnabled);

                /* 将助手消息添加到历史 */
                ChatCompletionAssistantMessageParam assistantMsg = accumulated.toAssistantMessageParam();
                messages.add(assistantMsg);

                /* 持久化助手消息（含思维链内容） */
                String toolCallsJson = accumulated.hasToolCalls()
                        ? accumulated.getToolCallsJson() : null;
                String reasoningContent = accumulated.getReasoningContent();
                memoryService.addMessage(turnId, "assistant",
                        accumulated.getFullContent(), null, null,
                        request.getModel() != null ? request.getModel() : modelName,
                        toolCallsJson, reasoningContent);

                if (accumulated.hasToolCalls()) {
                    /* 执行工具调用 */
                    for (AccumulatedToolCall tc : accumulated.getToolCalls()) {
                        /* 执行工具 */
                        String result = executeTool(tc.name, tc.arguments.toString());

                        /* 推送工具结果事件 */
                        emitEvent(emitter, "tool_result", Map.of(
                                "id", tc.id,
                                "name", tc.name,
                                "result", result
                        ));

                        /* 添加工具消息到历史 */
                        ChatCompletionToolMessageParam toolMsg = ChatCompletionToolMessageParam.builder()
                                .toolCallId(tc.id)
                                .content(result)
                                .build();
                        messages.add(toolMsg);

                        /* 持久化工具消息 */
                        memoryService.addToolMessage(turnId, tc.id, result);
                    }
                    round++;
                } else {
                    /* 最终回答，退出循环 */
                    break;
                }
            }

            /* 5. 发送完成事件 */
            emitEvent(emitter, "done", Map.of(
                    "conversationId", conversationId,
                    "turnId", turnId,
                    "totalRounds", round
            ));

        } catch (Exception e) {
            log.error("Agent 循环异常", e);
            emitEvent(emitter, "error", Map.of("message",
                    e.getMessage() != null ? e.getMessage() : "未知错误"));
        }
    }

    // ============================================================
    // ==================== 流式 LLM 调用 =========================
    // ============================================================

    /**
     * 流式调用 LLM，累积响应并通过 SSE 推送文本片段
     *
     * <p>处理流程：
     * <ol>
     *   <li>调用 OpenAI SDK 的流式 API</li>
     *   <li>逐个处理 chunk，提取文本内容、思维链内容和工具调用增量</li>
     *   <li>文本内容实时推送给客户端（text_delta 事件）</li>
     *   <li>思维链内容实时推送给客户端（reasoning_delta 事件）</li>
     *   <li>工具调用增量累积，流结束后统一处理</li>
     * </ol>
     *
     * @param params          LLM 请求参数
     * @param emitter         SSE 发射器
     * @param thinkingEnabled 是否开启思考模式
     * @return 累积的完整响应
     */
    private AccumulatedResponse streamLlmResponse(ChatCompletionCreateParams params,
                                                   SseEmitter emitter,
                                                   boolean thinkingEnabled) {
        AccumulatedResponse accumulated = new AccumulatedResponse();

        /* 使用 OpenAI SDK 的流式 API */
        try (var streamResponse = client.chat().completions().createStreaming(params)) {
            streamResponse.stream().forEach(chunk -> {
                /* 跳过空 choices */
                if (chunk.choices().isEmpty()) return;

                var choice = chunk.choices().get(0);
                var delta = choice.delta();

                /* 处理思维链内容增量（思考模式专用） */
                if (thinkingEnabled) {
                    /* reasoning_content 是 DeepSeek 等推理模型的非标准字段，
                     * OpenAI Java SDK 不直接提供 getter，需要通过 _additionalProperties() 获取 */
                    Map<String, JsonValue> deltaProps = delta._additionalProperties();
                    if (deltaProps != null) {
                        JsonValue reasoningValue = deltaProps.get("reasoning_content");
                        if (reasoningValue != null) {
                            /* reasoning_content 可能是字符串或 null，使用 asString() 获取字符串值 */
                            Optional<String> reasoningOpt = reasoningValue.asString();
                            String reasoningText = reasoningOpt.orElse(null);
                            if (reasoningText != null && !reasoningText.isEmpty()) {
                                accumulated.appendReasoningContent(reasoningText);
                                emitEvent(emitter, "reasoning_delta",
                                        Map.of("content", reasoningText));
                            }
                        }
                    }
                }

                /* 处理文本内容增量 */
                delta.content().ifPresent(content -> {
                    accumulated.appendContent(content);
                    emitEvent(emitter, "text_delta", Map.of("content", content));
                });

                /* 处理工具调用增量 */
                delta.toolCalls().ifPresent(toolCallDeltas -> {
                    for (var tcDelta : toolCallDeltas) {
                        accumulated.appendToolCallDelta(tcDelta);
                    }
                });
            });
        } catch (Exception e) {
            throw new RuntimeException("流式调用 LLM 失败: " + e.getMessage(), e);
        }

        /* 如果有工具调用，推送工具调用事件 */
        if (accumulated.hasToolCalls()) {
            for (AccumulatedToolCall tc : accumulated.getToolCalls()) {
                emitEvent(emitter, "tool_call", Map.of(
                        "id", tc.id,
                        "name", tc.name,
                        "arguments", tc.arguments
                ));
            }
        }

        return accumulated;
    }

    // ============================================================
    // ==================== 消息历史构建 ===========================
    // ============================================================

    /**
     * 将消息对象添加到 LLM 请求参数构建器中
     *
     * <p>由于 OpenAI SDK 的 addMessage() 方法有多个重载，
     * 分别接受不同类型的消息参数，此方法根据实际类型分发调用。
     *
     * @param builder LLM 请求参数构建器
     * @param msg     消息对象（*MessageParam 类型之一）
     */
    private void addMessageToBuilder(ChatCompletionCreateParams.Builder builder, Object msg) {
        if (msg instanceof ChatCompletionSystemMessageParam m) {
            builder.addMessage(m);
        } else if (msg instanceof ChatCompletionUserMessageParam m) {
            builder.addMessage(m);
        } else if (msg instanceof ChatCompletionAssistantMessageParam m) {
            builder.addMessage(m);
        } else if (msg instanceof ChatCompletionToolMessageParam m) {
            builder.addMessage(m);
        } else {
            log.warn("未知消息类型: {}", msg.getClass().getName());
        }
    }

    /**
     * 从数据库加载对话历史，构建 LLM 请求参数中的消息列表
     *
     * <p>构建逻辑：
     * <ol>
     *   <li>如果是新会话，添加系统提示词</li>
     *   <li>如果指定了锚点 turn，加载从根到该 turn 的祖先链消息</li>
     *   <li>将每条消息转换为对应的 *MessageParam</li>
     * </ol>
     *
     * <p>消息类型转换：
     * <table border="1">
     *   <tr><th>role</th><th>转换为</th><th>特殊处理</th></tr>
     *   <tr><td>system</td><td>ChatCompletionSystemMessageParam</td><td>无</td></tr>
     *   <tr><td>user</td><td>ChatCompletionUserMessageParam</td><td>无</td></tr>
     *   <tr><td>assistant</td><td>ChatCompletionAssistantMessageParam</td><td>可能包含 tool_calls</td></tr>
     *   <tr><td>tool</td><td>ChatCompletionToolMessageParam</td><td>需要 tool_call_id</td></tr>
     * </table>
     *
     * @param messages          消息列表（输出参数，向其中追加消息）
     * @param conversationId    会话 ID
     * @param request           对话请求（用于获取系统提示词）
     * @param isNewConversation 是否新建会话
     * @param anchorTurnId      锚点 turn ID（null 表示新建会话，无需加载历史）
     */
    private void buildMessageHistory(List<Object> messages,
                                     Integer conversationId, ChatRequest request,
                                     boolean isNewConversation,
                                     Integer anchorTurnId) {

        /* 1. 添加系统提示词
         *
         * 每次请求都添加系统提示词，因为 system prompt 不持久化到数据库。
         * （数据库只存 user/assistant/tool 三种角色的消息）
         */
        String systemPrompt = request.getSystemPrompt() != null
                ? request.getSystemPrompt() : DEFAULT_SYSTEM_PROMPT;
        messages.add(ChatCompletionSystemMessageParam.builder()
                .content(systemPrompt)
                .build());

        /* 2. 加载历史消息：从根到锚点 turn 的祖先链
         *
         * 祖先链查询范围：root → ... → anchorTurnId
         * 注意：anchorTurnId 是新 turn 的父节点，所以查询结果不包含
         *       刚刚持久化到新 turn 下的当前用户消息。
         */
        if (anchorTurnId != null) {
            List<Message> history = memoryService.getAncestorChainMessages(conversationId, anchorTurnId);
            convertHistoryToMessages(messages, history);
        }

        /* 3. 添加当前用户消息
         *
         * 祖先链查询只到 anchorTurnId，不包含新 turn 下的用户消息，
         * 所以需要手动添加当前用户消息到列表末尾。
         */
        messages.add(ChatCompletionUserMessageParam.builder()
                .content(request.getMessage())
                .build());
    }

    /**
     * 将数据库中的历史消息转换为 LLM API 的 MessageParam 对象
     *
     * <p>处理四种消息角色：
     * <ul>
     *   <li>system → ChatCompletionSystemMessageParam</li>
     *   <li>user → ChatCompletionUserMessageParam</li>
     *   <li>assistant → ChatCompletionAssistantMessageParam（含 tool_calls 和 reasoning_content 重建）</li>
     *   <li>tool → ChatCompletionToolMessageParam</li>
     * </ul>
     *
     * @param messages 消息列表（输出参数）
     * @param history  数据库中的历史消息
     */
    private void convertHistoryToMessages(List<Object> messages, List<Message> history) {
        for (Message msg : history) {
            switch (msg.getRole()) {
                case "system":
                    messages.add(ChatCompletionSystemMessageParam.builder()
                            .content(msg.getContent() != null ? msg.getContent() : "")
                            .build());
                    break;

                case "user":
                    messages.add(ChatCompletionUserMessageParam.builder()
                            .content(msg.getContent() != null ? msg.getContent() : "")
                            .build());
                    break;

                case "assistant":
                    /* 助手消息可能包含工具调用和思维链内容 */
                    ChatCompletionAssistantMessageParam.Builder assistantBuilder =
                            ChatCompletionAssistantMessageParam.builder()
                                    .content(msg.getContent() != null ? msg.getContent() : "");

                    /* 如果有 tool_calls_json，重建工具调用列表 */
                    if (msg.getToolCallsJson() != null && !msg.getToolCallsJson().isEmpty()) {
                        try {
                            JsonNode tcArray = objectMapper.readTree(msg.getToolCallsJson());
                            for (JsonNode tcNode : tcArray) {
                                assistantBuilder.addToolCall(
                                        ChatCompletionMessageFunctionToolCall.builder()
                                                .id(tcNode.get("id").asText())
                                                .function(ChatCompletionMessageFunctionToolCall.Function.builder()
                                                        .name(tcNode.get("name").asText())
                                                        .arguments(tcNode.get("arguments").asText())
                                                        .build())
                                                .build()
                                );
                            }
                        } catch (JsonProcessingException e) {
                            log.warn("解析 tool_calls_json 失败，跳过工具调用重建: {}", e.getMessage());
                        }
                    }

                    /* 如果有 reasoning_content，通过 additionalProperty 传递给 API */
                    if (msg.getReasoningContent() != null && !msg.getReasoningContent().isEmpty()) {
                        assistantBuilder.putAdditionalProperty("reasoning_content",
                                JsonValue.from(msg.getReasoningContent()));
                    }

                    messages.add(assistantBuilder.build());
                    break;

                case "tool":
                    messages.add(ChatCompletionToolMessageParam.builder()
                            .toolCallId(msg.getToolCallId())
                            .content(msg.getContent() != null ? msg.getContent() : "")
                            .build());
                    break;

                default:
                    log.warn("未知消息角色: {}", msg.getRole());
            }
        }
    }
    // ============================================================

    /**
     * 调试模式：将构建好的消息上下文通过 SSE 推送给客户端
     *
     * <p>推送内容包括：
     * <ul>
     *   <li>加载模式（ancestor_chain / new_conversation）</li>
     *   <li>会话 ID</li>
     *   <li>锚点 turn ID（加载上下文时使用的目标 turn）</li>
     *   <li>消息数量</li>
     *   <li>消息列表（使用 Jackson 序列化，保留完整消息结构）</li>
     * </ul>
     *
     * @param emitter          SSE 发射器
     * @param messages         构建好的消息列表
     * @param conversationId   会话 ID
     * @param anchorTurnId     锚点 turn ID（null 表示新建会话）
     * @param isNewConversation 是否新建会话
     */
    private void sendDebugContext(SseEmitter emitter, List<Object> messages,
                                  Integer conversationId, Integer anchorTurnId,
                                  boolean isNewConversation) {
        try {
            String mode = isNewConversation ? "new_conversation" : "ancestor_chain";

            /* 构建调试上下文数据 */
            Map<String, Object> debugData = new java.util.LinkedHashMap<>();
            debugData.put("mode", mode);
            debugData.put("conversationId", conversationId);
            debugData.put("anchorTurnId", anchorTurnId);
            debugData.put("messageCount", messages.size());

            /* 使用 Jackson 直接序列化消息列表，避免逐个类型转换 */
            debugData.put("messages", messages);

            /* 通过 SSE 推送调试上下文 */
            String json = objectMapper.writeValueAsString(debugData);
            SseEmitter.SseEventBuilder event = SseEmitter.event()
                    .name("debug_context")
                    .data(json);
            emitter.send(event);
            log.info("调试上下文已推送: mode={}, convId={}, anchorTurnId={}, msgCount={}",
                    mode, conversationId, anchorTurnId, messages.size());
        } catch (Exception e) {
            log.warn("推送调试上下文失败: {}", e.getMessage());
            try {
                emitEvent(emitter, "debug_context_error",
                        Map.of("error", e.getMessage()));
            } catch (Exception ignored) {
                /* 忽略 SSE 推送失败 */
            }
        }
    }

    // ============================================================

    /**
     * 构建 JSON Schema 格式的工具参数定义
     *
     * <p>使用 FunctionParameters + JsonValue 构建 OpenAI Function Calling
     * 所需的 JSON Schema 参数对象。
     *
     * @param properties 属性映射（属性名 → 属性 Schema Map）
     * @param required   必填属性名列表
     * @return FunctionParameters 对象
     */
    private FunctionParameters buildParameters(Map<String, Map<String, Object>> properties,
                                               List<String> required) {
        FunctionParameters.Builder paramsBuilder = FunctionParameters.builder();
        paramsBuilder.putAdditionalProperty("type", JsonValue.from("object"));

        /* 构建 properties */
        Map<String, JsonValue> propsMap = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Object>> entry : properties.entrySet()) {
            propsMap.put(entry.getKey(), JsonValue.from(entry.getValue()));
        }
        paramsBuilder.putAdditionalProperty("properties", JsonValue.from(propsMap));

        /* 构建 required */
        if (required != null && !required.isEmpty()) {
            paramsBuilder.putAdditionalProperty("required", JsonValue.from(required));
        }

        return paramsBuilder.build();
    }

    /**
     * 向 LLM 请求参数中添加工具定义
     *
     * <p>将所有可用工具转换为 OpenAI Function Calling 格式，
     * 让 LLM 知道可以调用哪些工具以及各工具的参数格式。
     *
     * <p>当前支持的工具：
     * <ul>
     *   <li>GetWeather - 获取城市天气</li>
     *   <li>Calculator - 数学计算</li>
     *   <li>GetTime - 获取当前时间</li>
     *   <li>GetLocation - 获取当前位置</li>
     *   <li>KnowledgeSearch - 知识库检索（RAG）</li>
     * </ul>
     *
     * @param builder LLM 请求参数构建器
     */
    private void addToolDefinitions(ChatCompletionCreateParams.Builder builder) {
        /* GetWeather 工具 */
        builder.addTool(ChatCompletionFunctionTool.builder()
                .function(FunctionDefinition.builder()
                        .name("GetWeather")
                        .description("获取指定城市的天气信息")
                        .parameters(buildParameters(
                                Map.of("city", Map.of(
                                        "type", "string",
                                        "description", "城市名称，如'北京'、'上海'"
                                )),
                                List.of("city")
                        ))
                        .build())
                .build());

        /* Calculator 工具 */
        builder.addTool(ChatCompletionFunctionTool.builder()
                .function(FunctionDefinition.builder()
                        .name("Calculator")
                        .description("执行基本的数学计算")
                        .parameters(buildParameters(
                                Map.of(
                                        "operand1", Map.of("type", "number", "description", "第一个操作数"),
                                        "operand2", Map.of("type", "number", "description", "第二个操作数"),
                                        "operator", Map.of("type", "string", "description", "运算符：add(加)、subtract(减)、multiply(乘)、divide(除)")
                                ),
                                List.of("operand1", "operand2", "operator")
                        ))
                        .build())
                .build());

        /* GetTime 工具 */
        builder.addTool(ChatCompletionFunctionTool.builder()
                .function(FunctionDefinition.builder()
                        .name("GetTime")
                        .description("获取当前时间")
                        .parameters(buildParameters(
                                Map.of("timezone", Map.of(
                                        "type", "string",
                                        "description", "时区，如'Asia/Shanghai'，默认为系统时区"
                                )),
                                null
                        ))
                        .build())
                .build());

        /* GetLocation 工具 */
        builder.addTool(ChatCompletionFunctionTool.builder()
                .function(FunctionDefinition.builder()
                        .name("GetLocation")
                        .description("获取当前位置信息")
                        .parameters(buildParameters(
                                Map.of("placeholder", Map.of(
                                        "type", "string",
                                        "description", "占位参数，实际执行时不使用"
                                )),
                                null
                        ))
                        .build())
                .build());

        /* KnowledgeSearch 工具：在知识库中检索相关文档片段 */
        builder.addTool(ChatCompletionFunctionTool.builder()
                .function(FunctionDefinition.builder()
                        .name("KnowledgeSearch")
                        .description("在知识库中检索与查询文本最相关的文档片段。"
                                + "当用户询问知识库中的内容（如已上传的文档、资料等）时使用此工具。"
                                + "传入自然语言查询文本，返回最相关的文档片段及其来源信息。")
                        .parameters(buildParameters(
                                Map.of(
                                        "query", Map.of(
                                                "type", "string",
                                                "description", "查询文本，用自然语言描述要检索的内容"
                                        ),
                                        "topK", Map.of(
                                                "type", "integer",
                                                "description", "返回结果数量，默认5，建议3~10"
                                        )
                                ),
                                List.of("query")
                        ))
                        .build())
                .build());

        /* ============ 知识图谱工具 ============ */

        /* SearchGraphEntities 工具：在知识图谱中向量搜索实体 */
        builder.addTool(ChatCompletionFunctionTool.builder()
                .function(FunctionDefinition.builder()
                        .name("SearchGraphEntities")
                        .description("在知识图谱中搜索与查询文本语义最相近的实体。"
                                + "将查询文本向量化后，对实体描述向量执行余弦相似度检索，返回最相关的实体。"
                                + "支持按实体类型过滤（如 Person、Organization 等）。"
                                + "适用于：模糊搜索实体、发现与某概念相关的实体、按类型查找实体。")
                        .parameters(buildParameters(
                                Map.of(
                                        "query", Map.of(
                                                "type", "string",
                                                "description", "查询文本，用自然语言描述要搜索的实体"
                                        ),
                                        "type", Map.of(
                                                "type", "string",
                                                "description", "实体类型过滤（如 Person、Organization），不传则搜索全部类型"
                                        ),
                                        "limit", Map.of(
                                                "type", "integer",
                                                "description", "返回结果数量，默认5，建议3~10"
                                        )
                                ),
                                List.of("query")
                        ))
                        .build())
                .build());

        /* GetGraphNeighbors 工具：查询实体的邻接节点 */
        builder.addTool(ChatCompletionFunctionTool.builder()
                .function(FunctionDefinition.builder()
                        .name("GetGraphNeighbors")
                        .description("查询知识图谱中指定实体的所有邻接节点。"
                                + "返回与该实体直接相连的实体及其连接关系，包括出边和入边。"
                                + "适用于：探索实体关系、图谱遍历、了解某实体的周边信息。")
                        .parameters(buildParameters(
                                Map.of(
                                        "entityId", Map.of(
                                                "type", "integer",
                                                "description", "中心实体 ID"
                                        )
                                ),
                                List.of("entityId")
                        ))
                        .build())
                .build());

        /* FindGraphPaths 工具：查找两个实体之间的路径 */
        builder.addTool(ChatCompletionFunctionTool.builder()
                .function(FunctionDefinition.builder()
                        .name("FindGraphPaths")
                        .description("在知识图谱中查找两个实体之间的所有路径。"
                                + "使用递归图遍历算法，返回从起始实体到目标实体的完整路径序列。"
                                + "每条路径包含每一步的源实体、关系和目标实体。"
                                + "适用于：关系推理、间接关联分析、多跳推理。")
                        .parameters(buildParameters(
                                Map.of(
                                        "sourceId", Map.of(
                                                "type", "integer",
                                                "description", "起始实体 ID"
                                        ),
                                        "targetId", Map.of(
                                                "type", "integer",
                                                "description", "目标实体 ID"
                                        ),
                                        "maxHops", Map.of(
                                                "type", "integer",
                                                "description", "最大跳数，默认3，范围1~5"
                                        )
                                ),
                                List.of("sourceId", "targetId")
                        ))
                        .build())
                .build());

        /* ListGraphEntities 工具：按类型列出实体 */
        builder.addTool(ChatCompletionFunctionTool.builder()
                .function(FunctionDefinition.builder()
                        .name("ListGraphEntities")
                        .description("列出知识图谱中指定类型的所有实体。"
                                + "用于了解图谱中已有的实体信息，获取实体 ID 以进行进一步的图查询。"
                                + "当需要概览图谱内容或为其他图查询工具提供实体 ID 时使用。"
                                + "可选类型：Person、Organization、Location、Event、Concept、Artifact、NaturalObject、Organism")
                        .parameters(buildParameters(
                                Map.of(
                                        "type", Map.of(
                                                "type", "string",
                                                "description", "实体类型（如 Person、Organization），必填"
                                        ),
                                        "limit", Map.of(
                                                "type", "integer",
                                                "description", "返回数量上限，默认20，最大200"
                                        )
                                ),
                                List.of("type")
                        ))
                        .build())
                .build());

        /* SearchGraphRelations 工具：关系名称+描述联合搜索 */
        builder.addTool(ChatCompletionFunctionTool.builder()
                .function(FunctionDefinition.builder()
                        .name("SearchGraphRelations")
                        .description("在知识图谱中搜索与查询文本语义最相近的关系。"
                                + "同时搜索关系类型名称和关系描述，返回最相关的关系及其实体信息。"
                                + "适用于：查找特定类型的关系、发现实体间的关联语义。"
                                + "示例查询：'工作于'、'位于'、'雇佣关系'、'合作'等。")
                        .parameters(buildParameters(
                                Map.of(
                                        "query", Map.of(
                                                "type", "string",
                                                "description", "查询文本，用自然语言描述要搜索的关系类型或语义"
                                        ),
                                        "limit", Map.of(
                                                "type", "integer",
                                                "description", "返回结果数量，默认5，建议3~10"
                                        )
                                ),
                                List.of("query")
                        ))
                        .build())
                .build());
    }

    /**
     * 获取所有可用工具的元信息列表
     *
     * <p>返回工具名称、描述和参数定义，供 API 端点暴露给前端/客户端使用。
     * 与 {@link #addToolDefinitions} 使用相同的工具定义，保持一致性。
     *
     * <p>返回结构示例：
     * <pre>
     * [
     *   {
     *     "name": "GetWeather",
     *     "description": "获取指定城市的天气信息",
     *     "parameters": {
     *       "type": "object",
     *       "properties": {
     *         "city": {"type":"string","description":"城市名称..."}
     *       },
     *       "required": ["city"]
     *     }
     *   },
     *   ...
     * ]
     * </pre>
     *
     * @return 工具元信息列表
     */
    public List<Map<String, Object>> getAvailableTools() {
        List<Map<String, Object>> tools = new ArrayList<>();

        /* GetWeather */
        tools.add(buildToolInfo("GetWeather",
                "获取指定城市的天气信息",
                Map.of("city", Map.of("type", "string", "description", "城市名称，如'北京'、'上海'")),
                List.of("city")));

        /* Calculator */
        tools.add(buildToolInfo("Calculator",
                "执行基本的数学计算",
                Map.of(
                        "operand1", Map.of("type", "number", "description", "第一个操作数"),
                        "operand2", Map.of("type", "number", "description", "第二个操作数"),
                        "operator", Map.of("type", "string", "description", "运算符：add(加)、subtract(减)、multiply(乘)、divide(除)")
                ),
                List.of("operand1", "operand2", "operator")));

        /* GetTime */
        tools.add(buildToolInfo("GetTime",
                "获取当前时间",
                Map.of("timezone", Map.of("type", "string", "description", "时区，如'Asia/Shanghai'，默认为系统时区")),
                null));

        /* GetLocation */
        tools.add(buildToolInfo("GetLocation",
                "获取当前位置信息",
                Map.of("placeholder", Map.of("type", "string", "description", "占位参数，实际执行时不使用")),
                null));

        /* KnowledgeSearch */
        tools.add(buildToolInfo("KnowledgeSearch",
                "在知识库中检索与查询文本最相关的文档片段。"
                + "当用户询问知识库中的内容（如已上传的文档、资料等）时使用此工具。"
                + "传入自然语言查询文本，返回最相关的文档片段及其来源信息。",
                Map.of(
                        "query", Map.of("type", "string", "description", "查询文本，用自然语言描述要检索的内容"),
                        "topK", Map.of("type", "integer", "description", "返回结果数量，默认5，建议3~10")
                ),
                List.of("query")));

        /* ============ 知识图谱工具 ============ */

        /* SearchGraphEntities */
        tools.add(buildToolInfo("SearchGraphEntities",
                "在知识图谱中搜索与查询文本语义最相近的实体。"
                + "将查询文本向量化后，对实体描述向量执行余弦相似度检索，返回最相关的实体。"
                + "支持按实体类型过滤（如 Person、Organization 等）。"
                + "适用于：模糊搜索实体、发现与某概念相关的实体、按类型查找实体。",
                Map.of(
                        "query", Map.of("type", "string", "description", "查询文本，用自然语言描述要搜索的实体"),
                        "type", Map.of("type", "string", "description", "实体类型过滤（如 Person、Organization），不传则搜索全部类型"),
                        "limit", Map.of("type", "integer", "description", "返回结果数量，默认5，建议3~10")
                ),
                List.of("query")));

        /* GetGraphNeighbors */
        tools.add(buildToolInfo("GetGraphNeighbors",
                "查询知识图谱中指定实体的所有邻接节点。"
                + "返回与该实体直接相连的实体及其连接关系，包括出边和入边。"
                + "适用于：探索实体关系、图谱遍历、了解某实体的周边信息。",
                Map.of(
                        "entityId", Map.of("type", "integer", "description", "中心实体 ID")
                ),
                List.of("entityId")));

        /* FindGraphPaths */
        tools.add(buildToolInfo("FindGraphPaths",
                "在知识图谱中查找两个实体之间的所有路径。"
                + "使用递归图遍历算法，返回从起始实体到目标实体的完整路径序列。"
                + "每条路径包含每一步的源实体、关系和目标实体。"
                + "适用于：关系推理、间接关联分析、多跳推理。",
                Map.of(
                        "sourceId", Map.of("type", "integer", "description", "起始实体 ID"),
                        "targetId", Map.of("type", "integer", "description", "目标实体 ID"),
                        "maxHops", Map.of("type", "integer", "description", "最大跳数，默认3，范围1~5")
                ),
                List.of("sourceId", "targetId")));

        /* ListGraphEntities */
        tools.add(buildToolInfo("ListGraphEntities",
                "列出知识图谱中指定类型的所有实体。"
                + "用于了解图谱中已有的实体信息，获取实体 ID 以进行进一步的图查询。"
                + "当需要概览图谱内容或为其他图查询工具提供实体 ID 时使用。"
                + "可选类型：Person、Organization、Location、Event、Concept、Artifact、NaturalObject、Organism",
                Map.of(
                        "type", Map.of("type", "string", "description", "实体类型（如 Person、Organization），必填"),
                        "limit", Map.of("type", "integer", "description", "返回数量上限，默认20，最大200")
                ),
                List.of("type")));

        /* SearchGraphRelations */
        tools.add(buildToolInfo("SearchGraphRelations",
                "在知识图谱中搜索与查询文本语义最相近的关系。"
                + "同时搜索关系类型名称和关系描述，返回最相关的关系及其实体信息。"
                + "适用于：查找特定类型的关系、发现实体间的关联语义。"
                + "示例查询：'工作于'、'位于'、'雇佣关系'、'合作'等。",
                Map.of(
                        "query", Map.of("type", "string", "description", "查询文本，用自然语言描述要搜索的关系类型或语义"),
                        "limit", Map.of("type", "integer", "description", "返回结果数量，默认5，建议3~10")
                ),
                List.of("query")));

        return tools;
    }

    /**
     * 构建单个工具的元信息 Map
     *
     * @param name        工具名称
     * @param description 工具描述
     * @param properties  参数属性映射（参数名 → {type, description}）
     * @param required    必填参数名列表（null 表示无必填参数）
     * @return 工具元信息
     */
    private Map<String, Object> buildToolInfo(String name, String description,
                                              Map<String, Object> properties,
                                              List<String> required) {
        Map<String, Object> parameters = new java.util.LinkedHashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        if (required != null && !required.isEmpty()) {
            parameters.put("required", required);
        }

        Map<String, Object> tool = new java.util.LinkedHashMap<>();
        tool.put("name", name);
        tool.put("description", description);
        tool.put("parameters", parameters);
        return tool;
    }

    // ============================================================
    // ==================== 工具执行 ===============================
    // ============================================================

    /**
     * 根据工具名称和参数 JSON 执行工具
     *
     * <p>使用 Jackson 将参数 JSON 反序列化为对应的工具对象，
     * 然后调用其 execute() 方法获取结果。
     *
     * @param name      工具名称
     * @param arguments 参数 JSON 字符串
     * @return 工具执行结果
     */
    private String executeTool(String name, String arguments) {
        try {
            switch (name) {
                case "GetWeather": {
                    GetWeather weather = objectMapper.readValue(arguments, GetWeather.class);
                    return weather.execute();
                }
                case "Calculator": {
                    Calculator calculator = objectMapper.readValue(arguments, Calculator.class);
                    return calculator.execute();
                }
                case "GetTime": {
                    GetTime getTime = objectMapper.readValue(arguments, GetTime.class);
                    return getTime.execute();
                }
                case "GetLocation": {
                    GetLocation location = objectMapper.readValue(arguments, GetLocation.class);
                    return location.execute();
                }
                case "KnowledgeSearch": {
                    /* 知识库检索工具：解析参数后调用 RagQueryService 执行向量检索 */
                    KnowledgeSearch ks = objectMapper.readValue(arguments, KnowledgeSearch.class);
                    return executeKnowledgeSearch(ks);
                }
                case "SearchGraphEntities": {
                    /* 图谱实体向量搜索 */
                    SearchGraphEntities sge = objectMapper.readValue(arguments, SearchGraphEntities.class);
                    return executeSearchGraphEntities(sge);
                }
                case "GetGraphNeighbors": {
                    /* 图谱邻接节点查询 */
                    GetGraphNeighbors ggn = objectMapper.readValue(arguments, GetGraphNeighbors.class);
                    return executeGetGraphNeighbors(ggn);
                }
                case "FindGraphPaths": {
                    /* 图谱路径查找 */
                    FindGraphPaths fgp = objectMapper.readValue(arguments, FindGraphPaths.class);
                    return executeFindGraphPaths(fgp);
                }
                case "ListGraphEntities": {
                    /* 按类型列出图谱实体 */
                    ListGraphEntities lge = objectMapper.readValue(arguments, ListGraphEntities.class);
                    return executeListGraphEntities(lge);
                }
                case "SearchGraphRelations": {
                    /* 图谱关系向量搜索 */
                    SearchGraphRelations sgr = objectMapper.readValue(arguments, SearchGraphRelations.class);
                    return executeSearchGraphRelations(sgr);
                }
                default:
                    return "错误：未知工具 '" + name + "'";
            }
        } catch (JsonProcessingException e) {
            log.error("工具参数解析失败: name={}, arguments={}", name, arguments, e);
            return "错误：工具参数解析失败 - " + e.getMessage();
        } catch (Exception e) {
            log.error("工具执行失败: name={}", name, e);
            return "错误：工具执行失败 - " + e.getMessage();
        }
    }

    /**
     * 执行知识库检索
     *
     * <p>调用 {@link RagQueryService#search} 进行向量相似度检索，
     * 将检索结果格式化为 LLM 易于理解的文本。
     *
     * <p>输出格式示例：
     * <pre>
     * 找到 3 条相关结果：
     *
     * [1] 来源：article.md（相似度：87.66%）
     * 测试金字塔是一种软件测试策略...
     *
     * [2] 来源：guide.md（相似度：76.55%）
     * 在测试金字塔中，底层是单元测试...
     *
     * [3] 来源：article.md（相似度：65.12%）
     * 顶层是端到端测试...
     * </pre>
     *
     * @param ks 检索参数（query + topK）
     * @return 格式化后的检索结果文本
     */
    private String executeKnowledgeSearch(KnowledgeSearch ks) {
        if (ks.query == null || ks.query.isBlank()) {
            return "错误：查询文本不能为空";
        }

        int topK = ks.topK != null ? ks.topK : 5;
        log.info("知识库检索工具调用: query=\"{}\", topK={}",
                ks.query.length() > 50 ? ks.query.substring(0, 50) + "..." : ks.query, topK);

        List<SearchHit> hits = ragQueryService.search(ks.query, topK);

        if (hits.isEmpty()) {
            return "未找到相关内容。请尝试更换关键词或确认知识库中已上传相关文档。";
        }

        /* 将检索结果格式化为文本，方便 LLM 理解和引用 */
        StringBuilder sb = new StringBuilder();
        sb.append("找到 ").append(hits.size()).append(" 条相关结果：\n\n");

        for (int i = 0; i < hits.size(); i++) {
            SearchHit hit = hits.get(i);
            sb.append("[").append(i + 1).append("] ")
              .append("来源：").append(hit.getFileName())
              .append("（相似度：").append(String.format("%.2f%%", hit.getSimilarity() * 100)).append("）\n")
              .append(hit.getContent()).append("\n");
            if (i < hits.size() - 1) {
                sb.append("\n");
            }
        }

        return sb.toString();
    }

    /**
     * 执行图谱实体向量搜索
     *
     * <p>将查询文本向量化后，在实体描述向量中搜索最相似的实体。
     * 格式化结果为 LLM 易于理解的文本。
     */
    private String executeSearchGraphEntities(SearchGraphEntities sge) {
        if (sge.query == null || sge.query.isBlank()) {
            return "错误：查询文本不能为空";
        }

        int limit = sge.limit != null ? sge.limit : 5;
        log.info("图谱实体搜索工具调用: query=\"{}\", type={}, limit={}",
                sge.query.length() > 50 ? sge.query.substring(0, 50) + "..." : sge.query,
                sge.type, limit);

        List<GraphEntity> entities = graphQueryService.searchEntities(sge.query, sge.type, limit);

        if (entities.isEmpty()) {
            return "未找到匹配的实体。请尝试更换查询关键词或调整实体类型过滤条件。";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("找到 ").append(entities.size()).append(" 个匹配实体：\n\n");

        for (int i = 0; i < entities.size(); i++) {
            GraphEntity e = entities.get(i);
            sb.append("[").append(i + 1).append("] ")
              .append("ID=").append(e.getId())
              .append(" | ").append(e.getName())
              .append(" | 类型：").append(e.getType());
            if (e.getDescription() != null && !e.getDescription().isEmpty()) {
                sb.append(" | 描述：").append(e.getDescription());
            }
            sb.append("\n");
        }

        sb.append("\n提示：可使用实体 ID 调用 GetGraphNeighbors 或 FindGraphPaths 工具进行图查询。");
        return sb.toString();
    }

    /**
     * 执行图谱邻接节点查询
     *
     * <p>查询指定实体的所有一跳邻居，格式化结果。
     */
    private String executeGetGraphNeighbors(GetGraphNeighbors ggn) {
        if (ggn.entityId == null) {
            return "错误：entityId 不能为空";
        }

        log.info("图谱邻接查询工具调用: entityId={}", ggn.entityId);

        try {
            NeighborResult result = graphQueryService.getNeighbors(ggn.entityId);

            if (result.getCenter() == null) {
                return "实体 " + ggn.entityId + " 不存在。";
            }

            GraphEntity center = result.getCenter();
            StringBuilder sb = new StringBuilder();
            sb.append("中心实体：[ID=").append(center.getId())
              .append("] ").append(center.getName())
              .append("（类型：").append(center.getType()).append("）\n\n");

            List<NeighborInfo> neighbors = result.getNeighbors();
            if (neighbors == null || neighbors.isEmpty()) {
                sb.append("该实体没有相邻节点。");
                return sb.toString();
            }

            sb.append("共 ").append(neighbors.size()).append(" 个邻居：\n\n");

            for (int i = 0; i < neighbors.size(); i++) {
                NeighborInfo info = neighbors.get(i);
                GraphEntity neighbor = info.getNeighbor();
                sb.append("[").append(i + 1).append("] ")
                  .append("方向：").append("outgoing".equals(info.getDirection()) ? "出边→" : "入边←")
                  .append(" | 关系：").append(info.getRelationship().getRelationType())
                  .append(" | 邻居：[ID=").append(neighbor.getId())
                  .append("] ").append(neighbor.getName())
                  .append("（类型：").append(neighbor.getType()).append("）");
                if (info.getRelationship().getDescription() != null
                        && !info.getRelationship().getDescription().isEmpty()) {
                    sb.append(" | 关系描述：").append(info.getRelationship().getDescription());
                }
                sb.append("\n");
            }

            sb.append("\n提示：可使用邻居实体 ID 进一步调用 GetGraphNeighbors 或 FindGraphPaths 工具。");
            return sb.toString();

        } catch (IllegalArgumentException e) {
            return "错误：" + e.getMessage();
        }
    }

    /**
     * 执行图谱路径查找
     *
     * <p>查找两个实体之间的所有路径，格式化结果。
     */
    private String executeFindGraphPaths(FindGraphPaths fgp) {
        if (fgp.sourceId == null || fgp.targetId == null) {
            return "错误：sourceId 和 targetId 不能为空";
        }

        int maxHops = fgp.maxHops != null ? fgp.maxHops : 3;
        log.info("图谱路径查找工具调用: sourceId={}, targetId={}, maxHops={}",
                fgp.sourceId, fgp.targetId, maxHops);

        List<GraphPath> paths = graphQueryService.findPaths(fgp.sourceId, fgp.targetId, maxHops);

        if (paths.isEmpty()) {
            return "未找到从实体 " + fgp.sourceId + " 到实体 " + fgp.targetId
                    + " 的路径(最大跳数:" + maxHops + ")。";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("找到 ").append(paths.size()).append(" 条路径")
                .append(" (from entity ").append(fgp.sourceId).append(" to entity ").append(fgp.targetId)
                .append(", maxHops=").append(maxHops).append("):\n");

        for (int i = 0; i < paths.size(); i++) {
            GraphPath path = paths.get(i);
            sb.append("路径 ").append(i + 1)
              .append("（").append(path.getHopCount()).append(" 跳）：\n");

            List<PathStep> steps = path.getSteps();
            if (steps != null) {
                for (int j = 0; j < steps.size(); j++) {
                    PathStep step = steps.get(j);
                    sb.append("  步骤 ").append(j + 1).append(": ")
                      .append(step.getSourceEntity().getName())
                      .append(" --[").append(step.getRelationship().getRelationType()).append("]--> ")
                      .append(step.getTargetEntity().getName());
                    if (step.getRelationship().getDescription() != null
                            && !step.getRelationship().getDescription().isEmpty()) {
                        sb.append("（").append(step.getRelationship().getDescription()).append("）");
                    }
                    sb.append("\n");
                }
            }
            if (i < paths.size() - 1) {
                sb.append("\n");
            }
        }

        return sb.toString();
    }

    /**
     * 执行按类型列出图谱实体
     *
     * <p>列出指定类型的实体，格式化结果，帮助 Agent 了解图谱中已有的实体。
     */
    private String executeListGraphEntities(ListGraphEntities lge) {
        if (lge.type == null || lge.type.isBlank()) {
            return "错误：type 参数不能为空。可选类型：Person、Organization、Location、Event、Concept、Artifact、NaturalObject、Organism";
        }

        int limit = lge.limit != null ? lge.limit : 20;
        log.info("图谱实体列表工具调用: type={}, limit={}", lge.type, limit);

        List<GraphEntity> entities = graphQueryService.listEntitiesByType(lge.type, limit);

        if (entities.isEmpty()) {
            return "未找到类型为 '" + lge.type + "' 的实体。";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("图谱中类型为 '").append(lge.type).append("' 的实体"
                + "（共 ").append(entities.size()).append(" 个）：\n\n");

        for (int i = 0; i < entities.size(); i++) {
            GraphEntity e = entities.get(i);
            sb.append("[").append(i + 1).append("] ")
              .append("ID=").append(e.getId())
              .append(" | ").append(e.getName());
            if (e.getDescription() != null && !e.getDescription().isEmpty()) {
                sb.append(" | ").append(e.getDescription());
            }
            sb.append("\n");
        }

        sb.append("\n提示：可使用实体 ID 调用 GetGraphNeighbors 或 FindGraphPaths 工具进行图查询。");
        return sb.toString();
    }

    /**
     * 执行图谱关系向量搜索
     *
     * <p>同时搜索关系类型名称和关系描述，格式化结果。
     */
    private String executeSearchGraphRelations(SearchGraphRelations sgr) {
        if (sgr.query == null || sgr.query.isBlank()) {
            return "错误：查询文本不能为空";
        }

        int limit = sgr.limit != null ? sgr.limit : 5;
        log.info("图谱关系搜索工具调用: query=\"{}\", limit={}",
                sgr.query.length() > 50 ? sgr.query.substring(0, 50) + "..." : sgr.query, limit);

        List<GraphRelationship> relationships = graphQueryService.searchRelationships(sgr.query, limit);

        if (relationships.isEmpty()) {
            return "未找到匹配的关系。请尝试更换查询关键词。";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("找到 ").append(relationships.size()).append(" 条匹配关系：\n\n");

        for (int i = 0; i < relationships.size(); i++) {
            GraphRelationship r = relationships.get(i);
            sb.append("[").append(i + 1).append("] ")
              .append("关系ID=").append(r.getId())
              .append(" | 类型：").append(r.getRelationType())
              .append(" | 主体ID=").append(r.getSubjectId())
              .append(" → 客体ID=").append(r.getObjectId());
            if (r.getDescription() != null && !r.getDescription().isEmpty()) {
                sb.append(" | 描述：").append(r.getDescription());
            }
            sb.append("\n");
        }

        sb.append("\n提示：可使用主体/客体 ID 调用 GetGraphNeighbors 或 FindGraphPaths 工具进行进一步图查询。");
        return sb.toString();
    }

    // ============================================================
    // ==================== SSE 辅助方法 ===========================
    // ============================================================

    /**
     * 发送 SSE 事件
     *
     * <p>将事件类型和数据以 SSE 格式推送给客户端。
     * SSE 格式：
     * <pre>
     * event: text_delta
     * data: {"content":"Hello"}
     * </pre>
     *
     * @param emitter SSE 发射器
     * @param event   事件类型
     * @param data    事件数据
     */
    private void emitEvent(SseEmitter emitter, String event, Object data) {
        try {
            String jsonData = objectMapper.writeValueAsString(data);
            emitter.send(SseEmitter.event()
                    .name(event)
                    .data(jsonData));
        } catch (IOException e) {
            log.warn("SSE 事件发送失败（客户端可能已断开）: event={}", event, e);
        }
    }

    // ============================================================
    // ==================== 内部数据类 =============================
    // ============================================================

    /**
     * 累积的 LLM 流式响应
     *
     * <p>在流式接收 LLM 响应时，需要累积文本内容、思维链内容和工具调用增量，
     * 最终组装为完整的响应对象。
     */
    private static class AccumulatedResponse {

        /** 累积的文本内容 */
        private final StringBuilder content = new StringBuilder();

        /** 累积的思维链内容（思考模式专用，如 DeepSeek-R1 的推理过程） */
        private final StringBuilder reasoningContent = new StringBuilder();

        /** 累积的工具调用（按 index 排序） */
        private final Map<Integer, AccumulatedToolCall> toolCalls = new LinkedHashMap<>();

        /**
         * 追加文本内容
         */
        void appendContent(String text) {
            content.append(text);
        }

        /**
         * 追加思维链内容（思考模式专用）
         *
         * <p>推理模型（如 DeepSeek-R1）在输出最终回答之前会先输出思维链，
         * 每个流式 chunk 可能包含一段思维链文本。
         *
         * @param text 思维链片段
         */
        void appendReasoningContent(String text) {
            reasoningContent.append(text);
        }

        /**
         * 追加工具调用增量
         *
         * <p>流式响应中，工具调用的信息分多个 chunk 传输：
         * <ul>
         *   <li>第一个 chunk 包含 id 和 function.name</li>
         *   <li>后续 chunk 包含 function.arguments 的片段</li>
         * </ul>
         *
         * @param tcDelta 工具调用增量
         */
        void appendToolCallDelta(ChatCompletionChunk.Choice.Delta.ToolCall tcDelta) {
            /* index() 返回 long，转为 int 作为 Map key */
            int index = (int) tcDelta.index();
            AccumulatedToolCall tc = toolCalls.computeIfAbsent(index, i -> new AccumulatedToolCall());

            /* 第一个 chunk 包含 id */
            tcDelta.id().ifPresent(id -> tc.id = id);

            /* function 增量 */
            tcDelta.function().ifPresent(fn -> {
                fn.name().ifPresent(name -> tc.name = name);
                fn.arguments().ifPresent(args -> tc.arguments.append(args));
            });
        }

        /**
         * 是否包含工具调用
         */
        boolean hasToolCalls() {
            return !toolCalls.isEmpty();
        }

        /**
         * 获取完整的文本内容
         */
        String getFullContent() {
            return content.toString();
        }

        /**
         * 获取完整的思维链内容（思考模式专用）
         *
         * <p>如果未开启思考模式或模型未输出思维链，返回空字符串。
         */
        String getReasoningContent() {
            return reasoningContent.toString();
        }

        /**
         * 获取工具调用列表
         */
        List<AccumulatedToolCall> getToolCalls() {
            return new ArrayList<>(toolCalls.values());
        }

        /**
         * 将工具调用列表序列化为 JSON 字符串（用于持久化）
         *
         * <p>格式：[{"id":"call_xxx","name":"GetWeather","arguments":"{\"city\":\"北京\"}"},...]
         */
        String getToolCallsJson() {
            try {
                ObjectMapper mapper = new ObjectMapper();
                List<Map<String, String>> list = new ArrayList<>();
                for (AccumulatedToolCall tc : toolCalls.values()) {
                    list.add(Map.of(
                            "id", tc.id,
                            "name", tc.name,
                            "arguments", tc.arguments.toString()
                    ));
                }
                return mapper.writeValueAsString(list);
            } catch (JsonProcessingException e) {
                log.error("序列化工具调用列表失败", e);
                return "[]";
            }
        }

        /**
         * 转换为 ChatCompletionAssistantMessageParam（用于添加到对话历史）
         */
        ChatCompletionAssistantMessageParam toAssistantMessageParam() {
            ChatCompletionAssistantMessageParam.Builder builder =
                    ChatCompletionAssistantMessageParam.builder()
                            .content(content.toString());

            /* 如果有工具调用，添加到消息中 */
            if (hasToolCalls()) {
                for (AccumulatedToolCall tc : toolCalls.values()) {
                    /* 直接添加 ChatCompletionMessageFunctionToolCall，
                     * addToolCall 有重载方法接受此类型 */
                    builder.addToolCall(ChatCompletionMessageFunctionToolCall.builder()
                            .id(tc.id)
                            .function(ChatCompletionMessageFunctionToolCall.Function.builder()
                                    .name(tc.name)
                                    .arguments(tc.arguments.toString())
                                    .build())
                            .build()
                    );
                }
            }

            return builder.build();
        }
    }

    /**
     * 累积的工具调用数据
     *
     * <p>在流式响应中，一个工具调用的信息分散在多个 chunk 中：
     * <ul>
     *   <li>id - 工具调用唯一标识（第一个 chunk）</li>
     *   <li>name - 函数名称（第一个 chunk）</li>
     *   <li>arguments - 函数参数 JSON 片段（多个 chunk 累积）</li>
     * </ul>
     */
    private static class AccumulatedToolCall {
        /** 工具调用 ID */
        String id = "";
        /** 函数名称 */
        String name = "";
        /** 函数参数 JSON（累积） */
        StringBuilder arguments = new StringBuilder();
    }
}
