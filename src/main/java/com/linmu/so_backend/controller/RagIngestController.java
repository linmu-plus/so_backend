package com.linmu.so_backend.controller;

import com.linmu.so_backend.ConfigLoader;
import com.linmu.so_backend.service.RagIngestService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.*;

/**
 * RAG 文件入库控制器
 *
 * <p>接收用户上传的文件，转存到 setting.json 中 data_dir 指定的目录，
 * 然后调用 {@link RagIngestService} 完成解析、向量化、持久化流程。
 *
 * <p>主要功能：
 * <ul>
 *   <li>文件转存到数据目录，文件名冲突时自动加后缀（不可重名）</li>
 *   <li>调用 RagIngestService 完成入库</li>
 *   <li>支持单文件和多文件上传</li>
 *   <li>支持检查文件是否已入库</li>
 * </ul>
 *
 * <p>API 端点：
 * <ul>
 *   <li>POST /api/rag/ingest       - 上传文件并入库</li>
 *   <li>GET  /api/rag/check        - 检查文件是否已入库</li>
 *   <li>GET  /api/rag/info         - 获取入库信息</li>
 *   <li>GET  /api/rag/config       - 查看当前配置</li>
 *   <li>GET  /api/rag/health       - 健康检查</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/rag")
public class RagIngestController {

    private static final Logger log = LoggerFactory.getLogger(RagIngestController.class);

    /** 配置项 key：数据目录 */
    private static final String CONFIG_KEY_DATA_DIR = "data_dir";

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
    private final RagIngestService ragIngestService;

    @Autowired
    public RagIngestController(ConfigLoader configLoader, RagIngestService ragIngestService) {
        this.configLoader = configLoader;
        this.ragIngestService = ragIngestService;
    }

    /**
     * 获取并解析数据目录路径
     *
     * <p>从 setting.json 的 data_dir 配置中读取路径，相对于项目根目录解析。
     *
     * @return 绝对路径 Path 对象
     * @throws IOException 如果路径无效
     */
    private Path getDataDirectory() throws IOException {
        String relativePath = configLoader.getValue(CONFIG_KEY_DATA_DIR);
        if (relativePath == null || relativePath.trim().isEmpty()) {
            throw new IOException("data_dir 配置项为空或缺失");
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
     * @param dataDir 目标目录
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

    /**
     * 上传并入库单个文件
     *
     * <p>请求示例：
     * <pre>
     * curl -F "file=@article.md" http://localhost:8080/api/rag/ingest
     * </pre>
     *
     * @param file 用户上传的文件（form-data 字段名必须为 "file"）
     * @return 统一响应结构，包含入库结果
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

            // 5. 调用入库服务
            int docId = ragIngestService.ingestFile(targetPath.toString(), finalName);
            log.info("入库完成: docId={}, file={}", docId, finalName);

            // 6. 构造响应
            response.put("code", 200);
            response.put("message", "success");
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("docId", docId);
            data.put("originalName", originalName);
            data.put("fileName", finalName);
            data.put("storedPath", targetPath.toString());
            data.put("fileSize", file.getSize());
            response.put("data", data);
            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            log.warn("入库参数错误: {}", e.getMessage());
            response.put("code", 400);
            response.put("message", e.getMessage());
            return ResponseEntity.badRequest().body(response);

        } catch (IOException e) {
            log.error("文件 IO 异常", e);
            response.put("code", 500);
            response.put("message", "文件读写失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);

        } catch (Exception e) {
            log.error("入库失败", e);
            response.put("code", 500);
            response.put("message", "入库失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    /**
     * 批量上传并入库多个文件
     *
     * <p>请求示例：
     * <pre>
     * curl -F "files=@a.txt" -F "files=@b.txt" http://localhost:8080/api/rag/ingest/batch
     * </pre>
     *
     * @param files 多个文件
     * @return 每个文件的处理结果
     */
    @PostMapping(value = "/ingest/batch", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, Object>> ingestFiles(@RequestParam("files") MultipartFile[] files) {
        Map<String, Object> response = new LinkedHashMap<>();
        List<Map<String, Object>> results = new ArrayList<>();
        int successCount = 0;
        int failCount = 0;

        if (files == null || files.length == 0) {
            response.put("code", 400);
            response.put("message", "未上传任何文件");
            return ResponseEntity.badRequest().body(response);
        }

        for (MultipartFile file : files) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("originalName", file.getOriginalFilename());

            if (file.isEmpty()) {
                item.put("success", false);
                item.put("error", "文件为空");
                results.add(item);
                failCount++;
                continue;
            }

            try {
                Path dataDir = getDataDirectory();
                String finalName = generateUniqueFileName(dataDir, file.getOriginalFilename());
                Path targetPath = dataDir.resolve(finalName);

                try (var in = file.getInputStream()) {
                    Files.copy(in, targetPath, StandardCopyOption.REPLACE_EXISTING);
                }
                int docId = ragIngestService.ingestFile(targetPath.toString(), finalName);

                item.put("success", true);
                item.put("docId", docId);
                item.put("fileName", finalName);
                item.put("storedPath", targetPath.toString());
                results.add(item);
                successCount++;

            } catch (Exception e) {
                log.error("处理文件失败: {}", file.getOriginalFilename(), e);
                item.put("success", false);
                item.put("error", e.getMessage());
                results.add(item);
                failCount++;
            }
        }

        response.put("code", 200);
        response.put("message", "batch processed");
        response.put("total", files.length);
        response.put("successCount", successCount);
        response.put("failCount", failCount);
        response.put("results", results);
        return ResponseEntity.ok(response);
    }

    /**
     * 查询所有已入库文档
     *
     * <p>支持分页与按文件类型过滤：
     * <pre>
     * # 默认查询（第 1 页，每页 20 条）
     * curl "http://localhost:8080/api/rag/ingest/list"
     *
     * # 分页查询
     * curl "http://localhost:8080/api/rag/ingest/list?page=2&size=10"
     *
     * # 按文件类型过滤
     * curl "http://localhost:8080/api/rag/ingest/list?fileExt=md"
     * </pre>
     *
     * @param page     页码（从 1 开始，默认 1）
     * @param size     每页大小（默认 20，最大 100）
     * @param fileExt  按文件扩展名过滤（可选，如 "md"、"txt"）
     * @return 分页结果，包含总数、页码、文档列表
     */
    @GetMapping("/list")
    public ResponseEntity<Map<String, Object>> listAll(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            @RequestParam(value = "fileExt", required = false) String fileExt) {
        Map<String, Object> response = new LinkedHashMap<>();

        // ========== 参数校验 ==========
        if (page < 1) page = 1;
        if (size < 1) size = 20;
        if (size > 100) size = 100;

        int offset = (page - 1) * size;

        try {
            // ========== 查询 ==========
            var pageResult = ragIngestService.listAllDocuments(offset, size, fileExt);

            // ========== 响应 ==========
            response.put("code", 200);
            response.put("message", "success");

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("total", pageResult.getTotal());
            data.put("page", page);
            data.put("size", size);
            data.put("totalPages", (int) Math.ceil((double) pageResult.getTotal() / size));
            data.put("fileExt", fileExt); // null 时也返回，方便前端判断
            data.put("items", pageResult.getDocuments());
            response.put("data", data);
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            log.error("查询文档列表异常", e);
            response.put("code", 500);
            response.put("message", "查询失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    /**
     * 根据 docId 删除入库记录（POST 方式）
     *
     * <p>支持通过 JSON body 传入 docId 和 deleteFile 标志：
     * <pre>
     * curl -X POST "http://localhost:8080/api/rag/ingest/delete" \
     *   -H "Content-Type: application/json" \
     *   -d '{"docId": 1, "deleteFile": false}'
     * </pre>
     *
     * <p>也支持通过 URL 参数传入：
     * <pre>
     * curl -X POST "http://localhost:8080/api/rag/ingest/delete?docId=1&deleteFile=true"
     * </pre>
     *
     * @param requestBody JSON 请求体，可包含 docId 和 deleteFile
     * @param docId       从 URL 参数兜底（当 body 中无 docId 时使用）
     * @param deleteFile  从 URL 参数兜底（当 body 中无 deleteFile 时使用）
     * @return 删除结果
     */
    @PostMapping("/ingest/delete")
    public ResponseEntity<Map<String, Object>> deleteByDocId(
            @RequestBody(required = false) Map<String, Object> requestBody,
            @RequestParam(value = "docId", required = false) Integer docIdParam,
            @RequestParam(value = "deleteFile", required = false) Boolean deleteFileParam) {
        Map<String, Object> response = new LinkedHashMap<>();

        // ========== 1. 参数提取（body 优先，URL 参数兜底） ==========
        Integer docId = null;
        boolean deleteFile = false;

        if (requestBody != null) {
            Object docIdObj = requestBody.get("docId");
            if (docIdObj instanceof Number) {
                docId = ((Number) docIdObj).intValue();
            }
            Object deleteFileObj = requestBody.get("deleteFile");
            if (deleteFileObj instanceof Boolean) {
                deleteFile = (Boolean) deleteFileObj;
            }
        }
        // URL 参数兜底
        if (docId == null) docId = docIdParam;
        if (deleteFileParam != null) deleteFile = deleteFileParam;

        // ========== 2. 参数校验 ==========
        if (docId == null || docId <= 0) {
            response.put("code", 400);
            response.put("message", "docId 不能为空且必须大于 0");
            return ResponseEntity.badRequest().body(response);
        }

        try {
            // 3. 查询文档信息（用于响应返回和可能的磁盘文件删除）
            var document = ragIngestService.getDocumentById(docId);
            if (document == null) {
                response.put("code", 404);
                response.put("message", "文档不存在: docId=" + docId);
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
            }

            // 4. 先删除数据库记录
            RagIngestService.DeleteResult result = ragIngestService.deleteByDocId(docId);
            log.info("删除数据库记录成功: docId={}, chunks={}", result.getDocId(), result.getChunkCount());

            // 5. 如果要求同时删除磁盘文件
            boolean fileDeleted = false;
            String fileDeleteMessage = null;
            String filePath = document.getFilePath();
            if (deleteFile && filePath != null) {
                try {
                    File file = new File(filePath);
                    if (file.exists() && file.isFile()) {
                        boolean deleted = file.delete();
                        if (deleted) {
                            fileDeleted = true;
                            log.info("删除磁盘文件成功: {}", filePath);
                        } else {
                            fileDeleteMessage = "文件删除失败（可能被占用）";
                            log.warn("磁盘文件删除失败: {}", filePath);
                        }
                    } else {
                        fileDeleteMessage = "文件不存在: " + filePath;
                    }
                } catch (Exception e) {
                    fileDeleteMessage = "文件删除异常: " + e.getMessage();
                    log.error("删除磁盘文件异常: {}", filePath, e);
                }
            }

            // 6. 构造响应
            response.put("code", 200);
            response.put("message", "success");
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("docId", result.getDocId());
            data.put("fileName", result.getFileName());
            data.put("filePath", result.getFilePath());
            data.put("chunkCount", result.getChunkCount());
            data.put("fileDeleted", fileDeleted);
            if (fileDeleteMessage != null) {
                data.put("fileDeleteMessage", fileDeleteMessage);
            }
            response.put("data", data);
            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            log.warn("删除失败: {}", e.getMessage());
            response.put("code", 404);
            response.put("message", e.getMessage());
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);

        } catch (Exception e) {
            log.error("删除文件异常: docId={}", docId, e);
            response.put("code", 500);
            response.put("message", "删除失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    /**
     * 获取已入库文档的详细信息
     *
     * @param docId 文档 ID
     * @return 文档实体信息
     */
    @GetMapping("/info")
    public ResponseEntity<Map<String, Object>> getInfo(@RequestParam("docId") Integer docId) {
        Map<String, Object> response = new LinkedHashMap<>();
        if (docId == null || docId <= 0) {
            response.put("code", 400);
            response.put("message", "docId 无效");
            return ResponseEntity.badRequest().body(response);
        }
        var document = ragIngestService.getDocumentById(docId);
        if (document == null) {
            response.put("code", 404);
            response.put("message", "文档不存在");
            response.put("docId", docId);
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
        }
        response.put("code", 200);
        response.put("data", document);
        return ResponseEntity.ok(response);
    }

    /**
     * 查看当前配置（data_dir 等）
     */
    @GetMapping("/config")
    public ResponseEntity<Map<String, Object>> getConfig() {
        Map<String, Object> response = new LinkedHashMap<>();
        try {
            Path dataDir = getDataDirectory();
            response.put("code", 200);
            response.put("dataDir", dataDir.toString());
            response.put("exists", Files.exists(dataDir));
        } catch (Exception e) {
            response.put("code", 500);
            response.put("message", e.getMessage());
        }
        return ResponseEntity.ok(response);
    }

    /**
     * 健康检查
     */
    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("code", 200);
        response.put("status", "UP");
        response.put("service", "rag-ingest");
        return ResponseEntity.ok(response);
    }
}
