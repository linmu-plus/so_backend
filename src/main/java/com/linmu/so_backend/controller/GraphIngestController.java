package com.linmu.so_backend.controller;

import com.linmu.so_backend.ConfigLoader;
import com.linmu.so_backend.service.GraphIngestService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.*;

/**
 * 知识图谱入库控制器
 *
 * <p>接收用户上传的文件，转存到 setting.json 中 graph_dir 指定的目录，
 * 然后调用 {@link GraphIngestService} 完成实体抽取、关系抽取、向量化、图谱持久化流程。
 *
 * <p>API 端点：
 * <ul>
 *   <li>POST   /api/graph/ingest    - 上传文件并构建知识图谱</li>
 *   <li>DELETE /api/graph/delete    - 按文件路径删除图谱记录</li>
 *   <li>GET    /api/graph/list      - 查看所有已入库的图谱文档列表</li>
 * </ul>
 *
 * @see GraphIngestService 知识图谱构建服务
 */
@RestController
@RequestMapping("/api/graph")
public class GraphIngestController {

    private static final Logger log = LoggerFactory.getLogger(GraphIngestController.class);

    /** 配置项 key：知识图谱文件目录 */
    private static final String CONFIG_KEY_GRAPH_DIR = "graph_dir";

    /** 文件大小限制：50MB */
    private static final long MAX_FILE_SIZE = 50 * 1024 * 1024L;

    /** 允许的文件扩展名（白名单） */
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            "txt", "md", "markdown", "log",
            "java", "py", "js", "ts", "jsx", "tsx",
            "json", "xml", "yaml", "yml",
            "html", "htm", "css", "sql",
            "c", "cpp", "h", "hpp", "go", "rs",
            "sh", "bat", "properties", "conf", "ini"
    );

    private final ConfigLoader configLoader;
    private final GraphIngestService graphIngestService;

    @Autowired
    public GraphIngestController(ConfigLoader configLoader, GraphIngestService graphIngestService) {
        this.configLoader = configLoader;
        this.graphIngestService = graphIngestService;
    }

    // ================================================================
    // ==================== 上传文件 → 构建图谱 ======================
    // ================================================================

    /**
     * 上传文件并构建知识图谱
     *
     * <p>请求示例：
     * <pre>
     * curl -F "file=@article.txt" http://localhost:8080/api/graph/ingest
     * </pre>
     *
     * <p>处理流程：
     * <ol>
     *   <li>校验文件（类型、大小）</li>
     *   <li>转存到 data_dir 目录</li>
     *   <li>调用 GraphIngestService 完成实体抽取、关系抽取、向量化、持久化</li>
     * </ol>
     *
     * @param file 用户上传的文件（form-data 字段名必须为 "file"）
     * @return 统一响应结构，包含 docId、entityCount、relationshipCount
     */
    @PostMapping(value = "/ingest", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, Object>> ingestFile(@RequestParam("file") MultipartFile file) {
        Map<String, Object> response = new LinkedHashMap<>();

        // 1. 校验文件
        if (file == null || file.isEmpty()) {
            response.put("code", 400);
            response.put("message", "文件为空");
            return ResponseEntity.badRequest().body(response);
        }

        String originalName = file.getOriginalFilename();
        if (!isAllowedFile(originalName)) {
            response.put("code", 400);
            response.put("message", "不支持的文件类型: " + originalName);
            return ResponseEntity.badRequest().body(response);
        }

        if (file.getSize() > MAX_FILE_SIZE) {
            response.put("code", 413);
            response.put("message", "文件过大，最大允许 " + (MAX_FILE_SIZE / 1024 / 1024) + "MB");
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(response);
        }

        try {
            // 2. 获取数据目录
            Path dataDir = getDataDirectory();

            // 3. 生成唯一文件名
            String finalName = generateUniqueFileName(dataDir, originalName);
            Path targetPath = dataDir.resolve(finalName);

            // 4. 转存文件
            try (var inputStream = file.getInputStream()) {
                Files.copy(inputStream, targetPath, StandardCopyOption.REPLACE_EXISTING);
            }
            log.info("文件转存成功: {} -> {}", originalName, targetPath);

            // 5. 调用图谱构建服务
            GraphIngestService.IngestResult result = graphIngestService.ingestFile(
                    targetPath.toString(), finalName);
            log.info("图谱构建完成: docId={}, entities={}, relationships={}",
                    result.getDocId(), result.getEntityCount(), result.getRelationshipCount());

            // 6. 构造响应
            response.put("code", 200);
            response.put("message", "success");
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("docId", result.getDocId());
            data.put("originalName", originalName);
            data.put("fileName", finalName);
            data.put("storedPath", targetPath.toString());
            data.put("fileSize", file.getSize());
            data.put("entityCount", result.getEntityCount());
            data.put("relationshipCount", result.getRelationshipCount());
            response.put("data", data);
            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            log.warn("图谱构建参数错误: {}", e.getMessage());
            response.put("code", 400);
            response.put("message", e.getMessage());
            return ResponseEntity.badRequest().body(response);

        } catch (IOException e) {
            log.error("文件 IO 异常", e);
            response.put("code", 500);
            response.put("message", "文件读写失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);

        } catch (Exception e) {
            log.error("图谱构建失败", e);
            response.put("code", 500);
            response.put("message", "图谱构建失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    // ================================================================
    // ==================== 删除图谱记录 ==============================
    // ================================================================

    /**
     * 按文件路径删除图谱记录（级联删除实体和关系）
     *
     * <p>请求示例：
     * <pre>
     * curl -X DELETE "http://localhost:8080/api/graph/delete?filePath=D:/data/article.txt"
     * </pre>
     *
     * @param filePath 文件的完整路径（必填）
     * @return 统一响应结构，包含被删除的文档及实体数量
     */
    @DeleteMapping("/delete")
    public ResponseEntity<Map<String, Object>> deleteByFilePath(
            @RequestParam("filePath") String filePath) {
        Map<String, Object> response = new LinkedHashMap<>();

        if (filePath == null || filePath.trim().isEmpty()) {
            response.put("code", 400);
            response.put("message", "filePath 参数不能为空");
            return ResponseEntity.badRequest().body(response);
        }

        try {
            GraphIngestService.DeleteResult result = graphIngestService.deleteByFilePath(filePath.trim());

            response.put("code", 200);
            response.put("message", "success");
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("docId", result.getDocId());
            data.put("fileName", result.getFileName());
            data.put("filePath", result.getFilePath());
            data.put("entityCount", result.getEntityCount());
            response.put("data", data);
            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            log.warn("删除图谱记录参数错误: {}", e.getMessage());
            response.put("code", 404);
            response.put("message", e.getMessage());
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);

        } catch (Exception e) {
            log.error("删除图谱记录失败", e);
            response.put("code", 500);
            response.put("message", "删除失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    // ================================================================
    // ==================== 查看图谱文档列表 ==========================
    // ================================================================

    /**
     * 查看所有已入库的图谱文档列表（含实体数和关系数统计）
     *
     * <p>请求示例：
     * <pre>
     * curl http://localhost:8080/api/graph/list
     * </pre>
     *
     * @return 图谱文档列表，每个文档包含 id、文件名、路径、大小、实体数、关系数、创建时间
     */
    @GetMapping("/list")
    public ResponseEntity<Map<String, Object>> listGraphDocuments() {
        Map<String, Object> response = new LinkedHashMap<>();

        try {
            List<GraphIngestService.GraphDocumentInfo> documents = graphIngestService.listGraphDocuments();

            response.put("code", 200);
            response.put("message", "success");
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("total", documents.size());
            data.put("documents", documents);
            response.put("data", data);
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            log.error("获取图谱文档列表失败", e);
            response.put("code", 500);
            response.put("message", "获取列表失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    // ================================================================
    // ==================== 工具方法 ==================================
    // ================================================================

    /**
     * 获取并解析数据目录路径
     *
     * <p>从 setting.json 的 data_dir 配置中读取路径，相对于项目根目录解析。
     *
     * @return 绝对路径 Path 对象
     * @throws IOException 如果路径无效
     */
    private Path getDataDirectory() throws IOException {
        String relativePath = configLoader.getValue(CONFIG_KEY_GRAPH_DIR);
        if (relativePath == null || relativePath.trim().isEmpty()) {
            throw new IOException("graph_dir 配置项为空或缺失");
        }

        // 相对路径以项目根目录（user.dir）为基准
        Path dataDir = Paths.get(relativePath).toAbsolutePath().normalize();
        if (!Files.exists(dataDir)) {
            Files.createDirectories(dataDir);
            log.info("创建数据目录: {}", dataDir);
        }
        return dataDir;
    }

    /**
     * 生成唯一的文件名（避免重名）
     *
     * <p>如果目标文件已存在，按以下规则重命名：
     * <ul>
     *   <li>test.txt → test_1.txt → test_2.txt ...</li>
     *   <li>无扩展名：file → file_1 → file_2 ...</li>
     *   <li>多次冲突后追加 UUID：file_999_abc123.txt</li>
     * </ul>
     *
     * @param dataDir      目标目录
     * @param originalName 原始文件名
     * @return 最终的文件名（不包含路径）
     */
    private String generateUniqueFileName(Path dataDir, String originalName) {
        if (originalName == null || originalName.isEmpty()) {
            originalName = "unnamed_" + System.currentTimeMillis();
        }

        Path target = dataDir.resolve(originalName);
        if (!Files.exists(target)) {
            return originalName;
        }

        // 拆分文件名和扩展名
        int dotIdx = originalName.lastIndexOf('.');
        String baseName;
        String extension;
        if (dotIdx > 0 && dotIdx < originalName.length() - 1) {
            baseName = originalName.substring(0, dotIdx);
            extension = originalName.substring(dotIdx); // 包含点号
        } else {
            baseName = originalName;
            extension = "";
        }

        // 尝试 _1, _2, _3 ... 后缀
        for (int i = 1; i < 1000; i++) {
            String candidate = baseName + "_" + i + extension;
            if (!Files.exists(dataDir.resolve(candidate))) {
                log.debug("文件名冲突，自动重命名: {} -> {}", originalName, candidate);
                return candidate;
            }
        }

        // 极端情况下追加 UUID
        String uuid = UUID.randomUUID().toString().substring(0, 8);
        String finalName = baseName + "_" + uuid + extension;
        log.warn("文件名多次冲突，使用 UUID: {}", finalName);
        return finalName;
    }

    /**
     * 校验文件扩展名
     *
     * @param fileName 文件名
     * @return 是否允许
     */
    private boolean isAllowedFile(String fileName) {
        if (fileName == null) return false;
        int dotIdx = fileName.lastIndexOf('.');
        if (dotIdx < 0 || dotIdx == fileName.length() - 1) {
            return false; // 无扩展名
        }
        String ext = fileName.substring(dotIdx + 1).toLowerCase();
        return ALLOWED_EXTENSIONS.contains(ext);
    }
}