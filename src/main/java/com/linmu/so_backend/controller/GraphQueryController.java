package com.linmu.so_backend.controller;

import com.linmu.so_backend.repository.model.GraphEntity;
import com.linmu.so_backend.repository.model.GraphPath;
import com.linmu.so_backend.repository.model.GraphRelationship;
import com.linmu.so_backend.repository.model.NeighborResult;
import com.linmu.so_backend.service.GraphQueryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识图谱查询控制器
 *
 * <p>提供知识图谱的实体和关系的分页查询接口。
 * 查询结果中向量字段已清除，减少网络传输开销。
 *
 * <p>API 端点：
 * <ul>
 *   <li>GET /api/graph/entities      - 分页查询实体（节点）列表</li>
 *   <li>GET /api/graph/relationships  - 分页查询关系（边）列表</li>
 * </ul>
 *
 * <p>使用示例：
 * <pre>
 * # 查询所有实体（第1页，每页20条）
 * curl "http://localhost:8080/api/graph/entities?page=1&size=20"
 *
 * # 按文档过滤实体
 * curl "http://localhost:8080/api/graph/entities?docId=1"
 *
 * # 按类型过滤实体
 * curl "http://localhost:8080/api/graph/entities?type=Person"
 *
 * # 查询所有关系
 * curl "http://localhost:8080/api/graph/relationships?page=1&size=20"
 *
 * # 按文档过滤关系
 * curl "http://localhost:8080/api/graph/relationships?docId=1"
 * </pre>
 *
 * @see GraphQueryService 图谱查询服务
 */
@RestController
@RequestMapping("/api/graph")
public class GraphQueryController {

    private static final Logger log = LoggerFactory.getLogger(GraphQueryController.class);

    private final GraphQueryService graphQueryService;

    @Autowired
    public GraphQueryController(GraphQueryService graphQueryService) {
        this.graphQueryService = graphQueryService;
    }

    // ================================================================
    // ==================== 实体（节点）查询 =========================
    // ================================================================

    /**
     * 分页查询实体（知识图谱节点）列表
     *
     * <p>支持按文档 ID 和实体类型进行过滤，返回分页结果。
     * 结果中不包含向量字段（descriptionEmbedding），减少网络传输开销。
     *
     * @param page 页码（从 1 开始，默认 1）
     * @param size 每页大小（默认 20，最大 100）
     * @param docId 文档 ID 过滤（可选）
     * @param type  实体类型过滤（可选，如 Person、Organization、Location 等）
     * @return 分页结果，包含 total、page、size、data（实体列表）
     */
    @GetMapping("/entities")
    public ResponseEntity<Map<String, Object>> queryEntities(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) Integer docId,
            @RequestParam(required = false) String type) {
        Map<String, Object> response = new LinkedHashMap<>();

        // 参数校验
        if (page < 1) page = 1;
        if (size < 1) size = 1;
        if (size > 100) size = 100;

        try {
            GraphQueryService.PageResult<GraphEntity> result = graphQueryService.queryEntities(page, size, docId, type);

            response.put("code", 200);
            response.put("message", "success");
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("total", result.getTotal());
            data.put("page", result.getPage());
            data.put("size", result.getSize());
            data.put("nodes", result.getData());
            response.put("data", data);
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            log.error("查询实体列表失败", e);
            response.put("code", 500);
            response.put("message", "查询失败: " + e.getMessage());
            return ResponseEntity.status(500).body(response);
        }
    }

    // ================================================================
    // ==================== 关系（边）查询 ===========================
    // ================================================================

    /**
     * 分页查询关系（知识图谱边）列表
     *
     * <p>支持按文档 ID 进行过滤，返回分页结果。
     * 结果中不包含向量字段（descriptionEmbedding），减少网络传输开销。
     *
     * @param page 页码（从 1 开始，默认 1）
     * @param size 每页大小（默认 20，最大 100）
     * @param docId 文档 ID 过滤（可选）
     * @return 分页结果，包含 total、page、size、data（关系列表）
     */
    @GetMapping("/relationships")
    public ResponseEntity<Map<String, Object>> queryRelationships(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) Integer docId) {
        Map<String, Object> response = new LinkedHashMap<>();

        // 参数校验
        if (page < 1) page = 1;
        if (size < 1) size = 1;
        if (size > 100) size = 100;

        try {
            GraphQueryService.PageResult<GraphRelationship> result = graphQueryService.queryRelationships(page, size, docId);

            response.put("code", 200);
            response.put("message", "success");
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("total", result.getTotal());
            data.put("page", result.getPage());
            data.put("size", result.getSize());
            data.put("edges", result.getData());
            response.put("data", data);
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            log.error("查询关系列表失败", e);
            response.put("code", 500);
            response.put("message", "查询失败: " + e.getMessage());
            return ResponseEntity.status(500).body(response);
        }
    }

    // ================================================================
    // ==================== 图结构查询 ================================
    // ================================================================

    /**
     * 查询实体的邻接节点（一跳邻居）
     *
     * <p>返回中心实体及其所有直接相连的邻居实体，包含连接关系和方向信息。
     * 用于图谱可视化的节点展开。
     *
     * <p>请求示例：
     * <pre>
     * curl "http://localhost:8080/api/graph/neighbors?entityId=5"
     * </pre>
     *
     * @param entityId 实体 ID（必填）
     * @return 邻接查询结果，包含 center 实体和 neighbors 列表
     */
    @GetMapping("/neighbors")
    public ResponseEntity<Map<String, Object>> getNeighbors(
            @RequestParam Integer entityId) {
        Map<String, Object> response = new LinkedHashMap<>();

        if (entityId == null) {
            response.put("code", 400);
            response.put("message", "entityId 参数不能为空");
            return ResponseEntity.badRequest().body(response);
        }

        try {
            NeighborResult result = graphQueryService.getNeighbors(entityId);

            response.put("code", 200);
            response.put("message", "success");
            response.put("data", result);
            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            log.warn("邻接查询参数错误: {}", e.getMessage());
            response.put("code", 404);
            response.put("message", e.getMessage());
            return ResponseEntity.status(404).body(response);

        } catch (Exception e) {
            log.error("邻接查询失败", e);
            response.put("code", 500);
            response.put("message", "查询失败: " + e.getMessage());
            return ResponseEntity.status(500).body(response);
        }
    }

    /**
     * 查找两个实体之间的路径
     *
     * <p>使用递归 CTE 实现图路径搜索，返回所有找到的路径。
     * 每条路径包含完整的步骤序列（源实体→关系→目标实体）。
     *
     * <p>请求示例：
     * <pre>
     * curl "http://localhost:8080/api/graph/paths?sourceId=5&targetId=12&maxHops=3"
     * </pre>
     *
     * @param sourceId 起始实体 ID（必填）
     * @param targetId 目标实体 ID（必填）
     * @param maxHops  最大跳数（1-5，默认 3）
     * @return 路径列表
     */
    @GetMapping("/paths")
    public ResponseEntity<Map<String, Object>> findPaths(
            @RequestParam Integer sourceId,
            @RequestParam Integer targetId,
            @RequestParam(defaultValue = "3") int maxHops) {
        Map<String, Object> response = new LinkedHashMap<>();

        if (sourceId == null || targetId == null) {
            response.put("code", 400);
            response.put("message", "sourceId 和 targetId 参数不能为空");
            return ResponseEntity.badRequest().body(response);
        }

        // 参数校验
        if (maxHops < 1) maxHops = 1;
        if (maxHops > 5) maxHops = 5;

        try {
            List<GraphPath> paths = graphQueryService.findPaths(sourceId, targetId, maxHops);

            response.put("code", 200);
            response.put("message", "success");
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("sourceId", sourceId);
            data.put("targetId", targetId);
            data.put("maxHops", maxHops);
            data.put("pathCount", paths.size());
            data.put("paths", paths);
            response.put("data", data);
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            log.error("路径查询失败", e);
            response.put("code", 500);
            response.put("message", "查询失败: " + e.getMessage());
            return ResponseEntity.status(500).body(response);
        }
    }
}