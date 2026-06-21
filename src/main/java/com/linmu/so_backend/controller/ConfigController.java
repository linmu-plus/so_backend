package com.linmu.so_backend.controller;

import com.linmu.so_backend.ConfigItem;
import com.linmu.so_backend.ConfigLoader;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Map;

/**
 * 配置管理 Controller
 *
 * <p>提供 setting.json 配置项的查询和修改接口，
 * 允许前端动态查看和修改系统配置（如 LLM API Key、模型名称等）。
 *
 * <p>API 列表：
 * <table border="1">
 *   <tr><th>方法</th><th>路径</th><th>说明</th></tr>
 *   <tr><td>GET</td><td>/api/config</td><td>获取所有配置项</td></tr>
 *   <tr><td>GET</td><td>/api/config/{key}</td><td>获取指定配置项</td></tr>
 *   <tr><td>PUT</td><td>/api/config/{key}</td><td>修改指定配置项的值</td></tr>
 * </table>
 *
 * <p>注意：修改配置后，新值会立即生效于后续的 Agent 对话请求，
 * 但不会影响已创建的 OpenAI 客户端实例（需要重启服务才能生效）。
 */
@RestController
@RequestMapping("/api/config")
public class ConfigController {

    private final ConfigLoader configLoader;

    /**
     * 构造函数
     *
     * @param configLoader 配置加载器
     */
    public ConfigController(ConfigLoader configLoader) {
        this.configLoader = configLoader;
    }

    /**
     * 获取所有配置项
     *
     * <p>返回 setting.json 中的所有配置项，包括 key、description 和 value。
     *
     * <p>请求示例：
     * <pre>
     * GET /api/config
     * </pre>
     *
     * <p>响应示例：
     * <pre>
     * [
     *   {
     *     "key": "LLM_BASE_URL",
     *     "description": "对话模型的 API 地址",
     *     "value": "https://api.deepseek.com"
     *   },
     *   {
     *     "key": "LLM_API_KEY",
     *     "description": "对话模型的 API 密钥",
     *     "value": "sk-xxxx"
     *   },
     *   ...
     * ]
     * </pre>
     *
     * @return 配置项列表
     */
    @GetMapping
    public ResponseEntity<Map<String, Object>> listConfigs() {
        return ResponseEntity.ok(Map.of("data", configLoader.getConfigItems()));
    }

    /**
     * 获取指定配置项
     *
     * <p>请求示例：
     * <pre>
     * GET /api/config/LLM_MODEL_NAME
     * </pre>
     *
     * <p>响应示例：
     * <pre>
     * {
     *   "key": "LLM_MODEL_NAME",
     *   "description": "对话模型的名称",
     *   "value": "deepseek-v4-flash"
     * }
     * </pre>
     *
     * @param key 配置项的 key
     * @return 配置项详情；如果 key 不存在返回 404
     */
    @GetMapping("/{key}")
    public ResponseEntity<ConfigItem> getConfig(@PathVariable String key) {
        ConfigItem item = configLoader.getConfigItem(key);
        if (item == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(item);
    }

    /**
     * 修改指定配置项的值
     *
     * <p>更新 setting.json 中指定配置项的 value，并持久化到文件。
     * 修改后立即生效于后续请求（通过 {@link ConfigLoader#getValue} 获取的值）。
     *
     * <p>请求示例：
     * <pre>
     * PUT /api/config/LLM_MODEL_NAME
     * Content-Type: application/json
     *
     * {
     *   "value": "deepseek-v4-pro"
     * }
     * </pre>
     *
     * <p>响应示例（返回更新后的完整配置项）：
     * <pre>
     * {
     *   "key": "LLM_MODEL_NAME",
     *   "description": "对话模型的名称",
     *   "value": "deepseek-v4-pro"
     * }
     * </pre>
     *
     * @param key      配置项的 key
     * @param body     请求体，包含 "value" 字段
     * @return 更新后的配置项；如果 key 不存在返回 404
     */
    @PutMapping("/{key}")
    public ResponseEntity<?> updateConfig(@PathVariable String key,
                                          @RequestBody Map<String, String> body) {
        String value = body.get("value");
        if (value == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "缺少 'value' 字段"));
        }

        if (configLoader.getConfigItem(key) == null) {
            return ResponseEntity.notFound().build();
        }

        try {
            configLoader.updateValue(key, value);
            return ResponseEntity.ok(configLoader.getConfigItem(key));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (IOException e) {
            return ResponseEntity.internalServerError()
                    .body(Map.of("error", "配置文件写入失败: " + e.getMessage()));
        }
    }
}
