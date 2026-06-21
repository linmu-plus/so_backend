package com.linmu.so_backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 配置文件加载器
 *
 * <p>Spring 启动时自动加载 classpath 下的 setting.json 配置文件，
 * 并将配置项缓存到自身，支持通过依赖注入获取使用。
 *
 * <p>支持运行时修改配置值并持久化回 setting.json 文件。
 *
 * <p>配置示例 (setting.json)：
 * <pre>
 * {
 *     "LLM_BASE_URL": {
 *         "description": "对话模型的 API 地址",
 *         "value": "https://api.deepseek.com"
 *     },
 *     ...
 * }
 * </pre>
 */
@Component
public class ConfigLoader {

    /** 缓存的配置项列表（可变，支持运行时更新） */
    private final List<ConfigItem> configItems;

    /** setting.json 文件对象，用于持久化写入 */
    private final File configFile;

    /** Jackson ObjectMapper，用于读写 JSON */
    private final ObjectMapper objectMapper;

    /**
     * 构造函数，Spring 自动注入 classpath 资源文件
     *
     * <p>注意：classpath 资源在构建后位于 target/classes/ 目录下，
     * 直接写入只会修改构建产物而非源文件。因此需要定位到源文件
     * src/main/resources/setting.json 进行持久化。
     *
     * @param resource classpath 下的 setting.json 资源
     * @throws IOException 如果配置文件读取失败
     */
    public ConfigLoader(@Value("classpath:setting.json") Resource resource) throws IOException {
        this.objectMapper = new ObjectMapper();

        /* 定位源文件：优先使用 src/main/resources/setting.json（开发环境），
         * 如果不存在（如 JAR 部署环境），则回退到 classpath 资源文件路径。
         * 读取和写入都使用同一个文件，确保一致性。 */
        File sourceFile = new File("src/main/resources/setting.json");
        if (sourceFile.exists()) {
            this.configFile = sourceFile;
        } else {
            /* JAR 部署环境：使用 classpath 资源路径（可能只读） */
            this.configFile = resource.getFile();
        }

        /* 从 configFile 读取，而非 classpath resource，
         * 确保读取和写入指向同一个文件 */
        JsonNode root = objectMapper.readTree(configFile);
        this.configItems = parseConfigItems(root);
    }

    /**
     * 获取所有配置项
     *
     * @return 配置项列表（可修改的副本）
     */
    public List<ConfigItem> getConfigItems() {
        return new ArrayList<>(configItems);
    }

    /**
     * 根据 key 获取配置项
     *
     * @param key 配置项的 key
     * @return 对应的配置项，如果不存在返回 null
     */
    public ConfigItem getConfigItem(String key) {
        return configItems.stream()
                .filter(item -> item.getKey().equals(key))
                .findFirst()
                .orElse(null);
    }

    /**
     * 根据 key 获取配置值
     *
     * @param key 配置项的 key
     * @return 配置值，如果不存在返回空字符串
     */
    public String getValue(String key) {
        ConfigItem item = getConfigItem(key);
        return item != null ? item.getValue() : "";
    }

    /**
     * 更新配置项的值并持久化到 setting.json 文件
     *
     * <p>更新流程：
     * <ol>
     *   <li>更新内存中的配置项</li>
     *   <li>读取原始 JSON 文件（保留 description 等字段）</li>
     *   <li>更新对应 key 的 value 字段</li>
     *   <li>写回文件</li>
     * </ol>
     *
     * @param key   配置项的 key
     * @param value 新的配置值
     * @throws IllegalArgumentException 如果 key 不存在
     * @throws IOException              如果文件写入失败
     */
    public void updateValue(String key, String value) throws IOException {
        ConfigItem item = getConfigItem(key);
        if (item == null) {
            throw new IllegalArgumentException("配置项不存在: " + key);
        }

        /* 1. 更新内存中的值 */
        item.setValue(value);

        /* 2. 读取原始 JSON 并更新对应字段 */
        ObjectNode root = (ObjectNode) objectMapper.readTree(configFile);
        JsonNode keyNode = root.get(key);
        if (keyNode != null && keyNode.isObject()) {
            ((ObjectNode) keyNode).put("value", value);
        }

        /* 3. 写回文件 */
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(configFile, root);

        /* 打印日志：配置已更新 */
        System.out.println("[ConfigLoader] 配置项已更新: " + key + " = " + value);
    }

    /**
     * 解析 JSON 节点为 ConfigItem 列表
     *
     * @param root JSON 根节点
     * @return 配置项列表
     */
    private List<ConfigItem> parseConfigItems(JsonNode root) {
        List<ConfigItem> items = new ArrayList<>();
        Iterator<String> fieldNames = root.fieldNames();
        while (fieldNames.hasNext()) {
            String fieldName = fieldNames.next();
            JsonNode node = root.get(fieldName);
            ConfigItem item = new ConfigItem()
                    .setKey(fieldName)
                    .setDescription(getText(node, "description"))
                    .setValue(getText(node, "value"));
            items.add(item);
        }
        return items;
    }

    /**
     * 安全获取 JSON 节点文本值
     *
     * @param parent    父节点
     * @param fieldName 字段名
     * @return 字段值，如果不存在则返回空字符串
     */
    private String getText(JsonNode parent, String fieldName) {
        JsonNode node = parent.get(fieldName);
        return (node != null && !node.isNull()) ? node.asText() : "";
    }
}
