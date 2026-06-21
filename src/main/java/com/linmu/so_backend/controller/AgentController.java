package com.linmu.so_backend.controller;

import com.linmu.so_backend.controller.dto.ChatRequest;
import com.linmu.so_backend.repository.model.Conversation;
import com.linmu.so_backend.service.AgentService;
import com.linmu.so_backend.service.MemoryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Agent 对话控制器
 *
 * <p>提供 Agent 对话的 REST API，支持 SSE 流式输出。
 * 核心端点为 {@code POST /api/agent/chat}，返回 SSE 流，
 * 客户端可通过 EventSource 或 fetch + ReadableStream 消费。
 *
 * <p>功能特性：
 * <ul>
 *   <li>流式对话（SSE）：支持文本增量、工具调用、思维链的实时推送</li>
 *   <li>思考模式：支持 DeepSeek-R1 等推理模型的思维链输出</li>
 *   <li>对话分支：支持从历史轮次创建分支，实现多路径探索</li>
 *   <li>会话管理：会话列表、详情、删除、重命名</li>
 * </ul>
 *
 * <p>API 列表：
 * <table border="1">
 *   <tr><th>方法</th><th>路径</th><th>说明</th></tr>
 *   <tr><td>POST</td><td>/api/agent/chat</td><td>流式对话（SSE）</td></tr>
 *   <tr><td>GET</td><td>/api/agent/tools</td><td>获取可用工具列表</td></tr>
 *   <tr><td>GET</td><td>/api/agent/conversations</td><td>列出会话</td></tr>
 *   <tr><td>GET</td><td>/api/agent/conversations/{id}</td><td>获取会话详情</td></tr>
 *   <tr><td>DELETE</td><td>/api/agent/conversations/{id}</td><td>删除会话</td></tr>
 *   <tr><td>PATCH</td><td>/api/agent/conversations/{id}/title</td><td>重命名会话</td></tr>
 * </table>
 */
@RestController
@RequestMapping("/api/agent")
public class AgentController {

    private static final Logger log = LoggerFactory.getLogger(AgentController.class);

    /** SSE 超时时间：5 分钟（Agent 循环可能涉及多轮工具调用） */
    private static final long SSE_TIMEOUT_MS = 300_000L;

    /** 异步执行线程池（用于在独立线程中运行 Agent 循环） */
    private final ExecutorService executorService = Executors.newCachedThreadPool();

    private final AgentService agentService;
    private final MemoryService memoryService;

    @Autowired
    public AgentController(AgentService agentService, MemoryService memoryService) {
        this.agentService = agentService;
        this.memoryService = memoryService;
    }

    // ============================================================
    // ==================== 流式对话 ===============================
    // ============================================================

    /**
     * 流式对话接口（SSE）
     *
     * <p>客户端发送对话请求后，服务端通过 SSE 流式推送 LLM 响应。
     * 支持新建会话、继续已有会话、从指定轮次分支对话。
     *
     * <p>请求示例：
     * <pre>
     * POST /api/agent/chat
     * Content-Type: application/json
     *
     * // 新建会话
     * {
     *     "message": "北京今天天气怎么样？"
     * }
     *
     * // 继续已有会话（在末尾追加）
     * {
     *     "message": "那上海呢？",
     *     "conversationId": 1
     * }
     *
     * // 从指定轮次继续（创建分支）
     * {
     *     "message": "换个角度思考",
     *     "conversationId": 1,
     *     "parentTurnId": 3
     * }
     *
     * // 开启思考模式（DeepSeek-R1 等推理模型）
     * {
     *     "message": "解这道数学题",
     *     "thinkingMode": true,
     *     "reasoningEffort": "max"
     * }
     *
     * // 调试模式（查看构建好的上下文）
     * {
     *     "message": "继续",
     *     "conversationId": 1,
     *     "parentTurnId": 3,
     *     "debug": true
     * }
     * </pre>
     *
     * <p>SSE 事件类型说明：
     * <table border="1">
     *   <tr><th>事件名</th><th>触发时机</th><th>数据示例</th></tr>
     *   <tr><td>conversation_created</td><td>新建会话</td><td>{"conversationId":1}</td></tr>
     *   <tr><td>debug_context</td><td>调试模式，LLM 调用前</td><td>{"mode":"ancestor_chain","messages":[...]}</td></tr>
     *   <tr><td>text_delta</td><td>文本增量</td><td>{"content":"让我"}</td></tr>
     *   <tr><td>reasoning_delta</td><td>思维链增量（思考模式）</td><td>{"content":"嗯，这个问题..."}</td></tr>
     *   <tr><td>tool_call</td><td>LLM 请求工具调用</td><td>{"id":"call_xxx","name":"GetWeather","arguments":"{\"city\":\"北京\"}"}</td></tr>
     *   <tr><td>tool_result</td><td>工具执行完成</td><td>{"id":"call_xxx","name":"GetWeather","result":"晴天，25°C"}</td></tr>
     *   <tr><td>done</td><td>循环结束</td><td>{"conversationId":1,"turnId":1,"totalRounds":2}</td></tr>
     *   <tr><td>error</td><td>发生错误</td><td>{"message":"错误描述"}</td></tr>
     * </table>
     *
     * @param request 对话请求
     * @return SSE 发射器
     */
    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@RequestBody ChatRequest request) {
        /* 参数校验 */
        if (request.getMessage() == null || request.getMessage().isBlank()) {
            SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
            try {
                emitter.send(SseEmitter.event()
                        .name("error")
                        .data("{\"message\":\"message 不能为空\"}"));
                emitter.complete();
            } catch (Exception ignored) {}
            return emitter;
        }

        /* 创建 SSE 发射器，设置超时时间 */
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);

        /* 注册回调：客户端断开连接时的处理 */
        emitter.onCompletion(() -> log.debug("SSE 连接完成"));
        emitter.onTimeout(() -> {
            log.warn("SSE 连接超时");
            emitter.complete();
        });
        emitter.onError(ex -> {
            log.warn("SSE 连接异常", ex);
            emitter.complete();
        });

        /* 在独立线程中运行 Agent 循环，避免阻塞 Servlet 线程 */
        executorService.submit(() -> {
            try {
                agentService.runAgentLoop(request, emitter);
                emitter.complete();
            } catch (Exception e) {
                log.error("Agent 循环执行异常", e);
                try {
                    emitter.send(SseEmitter.event()
                            .name("error")
                            .data("{\"message\":\"" + e.getMessage() + "\"}"));
                } catch (Exception ignored) {}
                emitter.completeWithError(e);
            }
        });

        return emitter;
    }

    // ============================================================
    // ==================== 工具列表 ===============================
    // ============================================================

    /**
     * 获取 Agent 可用的工具列表
     *
     * <p>返回当前 Agent 支持的所有工具定义，包括工具名称、描述和参数格式。
     * 前端可用于展示可用能力、生成工具调用 UI 等。
     *
     * <p>请求示例：
     * <pre>
     * GET /api/agent/tools
     * </pre>
     *
     * <p>响应示例：
     * <pre>
     * [
     *   {
     *     "name": "GetWeather",
     *     "description": "获取指定城市的天气信息",
     *     "parameters": {
     *       "type": "object",
     *       "properties": {
     *         "city": {"type":"string","description":"城市名称，如'北京'、'上海'"}
     *       },
     *       "required": ["city"]
     *     }
     *   },
     *   {
     *     "name": "KnowledgeSearch",
     *     "description": "在知识库中检索与查询文本最相关的文档片段...",
     *     "parameters": {
     *       "type": "object",
     *       "properties": {
     *         "query": {"type":"string","description":"查询文本..."},
     *         "topK": {"type":"integer","description":"返回结果数量..."}
     *       },
     *       "required": ["query"]
     *     }
     *   }
     * ]
     * </pre>
     *
     * @return 工具元信息列表
     */
    @GetMapping("/tools")
    public ResponseEntity<Map<String, Object>> listTools() {
        return ResponseEntity.ok(Map.of("data", agentService.getAvailableTools()));
    }

    // ============================================================
    // ==================== 会话管理 ===============================
    // ============================================================

    /**
     * 列出最近会话
     *
     * @param page    页码（从 1 开始，默认 1）
     * @param size    每页大小（默认 20）
     * @param ownerId 按用户过滤（可选）
     * @return 会话列表
     */
    @GetMapping("/conversations")
    public ResponseEntity<Map<String, Object>> listConversations(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String ownerId) {
        List<Conversation> conversations = memoryService.listConversations(page, size, ownerId);
        return ResponseEntity.ok(Map.of(
                "data", conversations,
                "page", page,
                "size", size
        ));
    }

    /**
     * 获取会话详情（含完整对话历史）
     *
     * @param id 会话 ID
     * @return 会话完整视图
     */
    @GetMapping("/conversations/{id}")
    public ResponseEntity<?> getConversation(@PathVariable Integer id) {
        MemoryService.ConversationView view = memoryService.loadFullConversation(id);
        if (view == null) {
            return ResponseEntity.status(404)
                    .body(Map.of("error", "会话不存在: id=" + id));
        }
        return ResponseEntity.ok(view);
    }

    /**
     * 删除会话
     *
     * @param id 会话 ID
     * @return 操作结果
     */
    @DeleteMapping("/conversations/{id}")
    public ResponseEntity<Map<String, Object>> deleteConversation(@PathVariable Integer id) {
        try {
            memoryService.deleteConversation(id);
            return ResponseEntity.ok(Map.of("success", true, "id", id));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(404)
                    .body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * 重命名会话
     *
     * @param id      会话 ID
     * @param body    请求体，包含 title 字段
     * @return 操作结果
     */
    @PatchMapping("/conversations/{id}/title")
    public ResponseEntity<Map<String, Object>> renameConversation(
            @PathVariable Integer id,
            @RequestBody Map<String, String> body) {
        String newTitle = body.get("title");
        if (newTitle == null || newTitle.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "title 不能为空"));
        }
        try {
            memoryService.renameConversation(id, newTitle);
            return ResponseEntity.ok(Map.of("success", true, "id", id, "title", newTitle));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(404)
                    .body(Map.of("error", e.getMessage()));
        }
    }
}
