package com.linmu.so_backend.controller;

import com.linmu.so_backend.controller.dto.SearchHit;
import com.linmu.so_backend.service.RagQueryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * RAG 检索控制器
 *
 * <p>提供基于向量相似度的检索接口，接收用户的提问或关键词，
 * 返回最相关的 Top-K 个文本块。
 *
 * <p>API 端点：
 * <ul>
 *   <li>GET  /api/rag/search            - 简单检索（query 参数）</li>
 *   <li>POST /api/rag/search            - 复杂检索（JSON body）</li>
 *   <li>GET  /api/rag/search/document   - 在指定文档内检索</li>
 * </ul>
 *
 * <p>使用示例：
 * <pre>
 * # GET 方式
 * curl "http://localhost:8080/api/rag/search?q=测试金字塔&topK=3"
 *
 * # POST 方式
 * curl -X POST http://localhost:8080/api/rag/search \
 *   -H "Content-Type: application/json" \
 *   -d '{"query":"测试金字塔","topK":3}'
 * </pre>
 */
@RestController
@RequestMapping("/api/rag")
public class RagQueryController {

    private static final Logger log = LoggerFactory.getLogger(RagQueryController.class);

    private final RagQueryService ragQueryService;

    @Autowired
    public RagQueryController(RagQueryService ragQueryService) {
        this.ragQueryService = ragQueryService;
    }

    /**
     * GET 方式检索（简单场景）
     *
     * <p>URL 示例：{@code /api/rag/search?q=测试金字塔&topK=3}
     *
     * @param q    查询文本（必填）
     * @param topK 返回数量（可选，默认 5，最大 100）
     * @return 检索结果
     */
    @GetMapping("/search")
    public ResponseEntity<Map<String, Object>> searchByGet(
            @RequestParam("q") String q,
            @RequestParam(value = "topK", defaultValue = "5") int topK) {
        return doSearch(q, topK);
    }

    /**
     * POST 方式检索（复杂场景）
     *
     * <p>JSON 示例：
     * <pre>
     * {
     *   "query": "测试金字塔",
     *   "topK": 3
     * }
     * </pre>
     *
     * @param requestBody 请求体，包含 query 和 topK
     * @return 检索结果
     */
    @PostMapping("/search")
    public ResponseEntity<Map<String, Object>> searchByPost(@RequestBody Map<String, Object> requestBody) {
        Object qObj = requestBody.get("query");
        if (qObj == null) {
            return errorResponse(400, "query 字段不能为空");
        }
        String q = qObj.toString();

        int topK = 5;
        Object topKObj = requestBody.get("topK");
        if (topKObj instanceof Number) {
            topK = ((Number) topKObj).intValue();
        }
        return doSearch(q, topK);
    }

    /**
     * 在指定文档内检索
     *
     * <p>URL 示例：{@code /api/rag/search/document?docId=1&q=测试金字塔&topK=3}
     *
     * @param docId 文档 ID（必填）
     * @param q     查询文本（必填）
     * @param topK  返回数量（默认 5）
     * @return 检索结果
     */
    @GetMapping("/search/document")
    public ResponseEntity<Map<String, Object>> searchInDocument(
            @RequestParam("docId") Integer docId,
            @RequestParam("q") String q,
            @RequestParam(value = "topK", defaultValue = "5") int topK) {
        Map<String, Object> response = new LinkedHashMap<>();

        if (q == null || q.trim().isEmpty()) {
            return errorResponse(400, "查询文本 q 不能为空");
        }

        try {
            List<SearchHit> hits = ragQueryService.searchInDocument(q, docId, topK);
            return successResponse(q, hits, docId);
        } catch (IllegalArgumentException e) {
            return errorResponse(400, e.getMessage());
        } catch (Exception e) {
            log.error("文档内检索失败: docId={}, query=\"{}\"", docId, q, e);
            return errorResponse(500, "检索失败: " + e.getMessage());
        }
    }

    // ==================== 私有辅助方法 ====================

    /**
     * 通用检索逻辑
     */
    private ResponseEntity<Map<String, Object>> doSearch(String q, int topK) {
        Map<String, Object> response = new LinkedHashMap<>();

        if (q == null || q.trim().isEmpty()) {
            return errorResponse(400, "查询文本 q 不能为空");
        }

        try {
            List<SearchHit> hits = ragQueryService.search(q, topK);
            return successResponse(q, hits, null);
        } catch (IllegalArgumentException e) {
            return errorResponse(400, e.getMessage());
        } catch (Exception e) {
            log.error("检索失败: query=\"{}\", topK={}", q, topK, e);
            return errorResponse(500, "检索失败: " + e.getMessage());
        }
    }

    /**
     * 构造成功响应
     */
    private ResponseEntity<Map<String, Object>> successResponse(String query, List<SearchHit> hits, Integer docId) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("code", 200);
        response.put("message", "success");

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("query", query);
        data.put("topK", hits.size());
        data.put("hitCount", hits.size());
        if (docId != null) {
            data.put("docId", docId);
        }
        data.put("hits", hits);
        response.put("data", data);
        return ResponseEntity.ok(response);
    }

    /**
     * 构造错误响应
     */
    private ResponseEntity<Map<String, Object>> errorResponse(int code, String message) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("code", code);
        response.put("message", message);
        return ResponseEntity.status(HttpStatus.valueOf(code)).body(response);
    }
}
