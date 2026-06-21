# 配置管理 API

> Base URL: `http://localhost:8080`

提供 `setting.json` 配置项的查询和修改接口，允许前端动态查看和修改系统配置。

## 目录

- [1. 获取所有配置项](#1-获取所有配置项)
- [2. 获取指定配置项](#2-获取指定配置项)
- [3. 修改指定配置项的值](#3-修改指定配置项的值)
- [配置项说明](#配置项说明)
- [注意事项](#注意事项)

---

## 1. 获取所有配置项

### `GET /api/config`

返回 `setting.json` 中的所有配置项，包括 key、description 和 value。

#### 请求

无参数。

#### 请求示例

```
GET /api/config
```

#### 响应示例

```json
{
    "data": [
        {
            "key": "LLM_BASE_URL",
            "description": "对话模型的 API 地址",
            "value": "https://api.deepseek.com"
        },
        {
            "key": "LLM_API_KEY",
            "description": "对话模型的 API 密钥",
            "value": "sk-xxxx"
        },
        {
            "key": "LLM_MODEL_NAME",
            "description": "对话模型的名称",
            "value": "deepseek-v4-flash"
        },
        {
            "key": "EMBEDDING_BASE_URL",
            "description": "嵌入模型的 API 地址",
            "value": "http://localhost:11434/v1"
        },
        {
            "key": "EMBEDDING_API_KEY",
            "description": "嵌入模型的 API 密钥",
            "value": "sk-embedding"
        },
        {
            "key": "EMBEDDING_MODEL_NAME",
            "description": "嵌入模型的名称",
            "value": "qwen3-embedding:0.6b"
        },
        {
            "key": "data_dir",
            "description": "知识库文件目录",
            "value": "data/cache"
        },
        {
            "key": "graph_dir",
            "description": "知识图谱文件目录",
            "value": "data/graph_cache"
        }
    ]
}
```

#### 响应字段说明

| 字段 | 类型 | 说明 |
|------|------|------|
| `data` | Array | 配置项列表 |
| `data[].key` | String | 配置项键名 |
| `data[].description` | String | 配置项描述 |
| `data[].value` | String | 配置项当前值 |

---

## 2. 获取指定配置项

### `GET /api/config/{key}`

根据 key 获取单个配置项详情。

#### 路径参数

| 参数 | 类型 | 必填 | 说明 |
|------|------|:----:|------|
| `key` | String | ✅ | 配置项的 key |

#### 请求示例

```
GET /api/config/LLM_MODEL_NAME
```

#### 响应示例

```json
{
    "key": "LLM_MODEL_NAME",
    "description": "对话模型的名称",
    "value": "deepseek-v4-flash"
}
```

#### 错误响应

| HTTP 状态码 | 响应体 | 说明 |
|:-----------:|--------|------|
| 404 | （空） | 配置项 key 不存在 |

---

## 3. 修改指定配置项的值

### `PUT /api/config/{key}`

更新 `setting.json` 中指定配置项的 value，并持久化到文件。

#### 路径参数

| 参数 | 类型 | 必填 | 说明 |
|------|------|:----:|------|
| `key` | String | ✅ | 配置项的 key |

#### 请求体

| 字段 | 类型 | 必填 | 说明 |
|------|------|:----:|------|
| `value` | String | ✅ | 新的配置值 |

#### 请求示例

```
PUT /api/config/LLM_MODEL_NAME
Content-Type: application/json

{
    "value": "deepseek-v4-pro"
}
```

#### 响应示例（200 OK）

返回更新后的完整配置项：

```json
{
    "key": "LLM_MODEL_NAME",
    "description": "对话模型的名称",
    "value": "deepseek-v4-pro"
}
```

#### 错误响应

| HTTP 状态码 | 响应体 | 说明 |
|:-----------:|--------|------|
| 400 | `{"error": "缺少 'value' 字段"}` | 请求体中缺少 value 字段 |
| 404 | （空） | 配置项 key 不存在 |
| 500 | `{"error": "配置文件写入失败: ..."}` | 文件写入异常 |

---

## 配置项说明

| Key | 说明 | 示例值 |
|-----|------|--------|
| `LLM_BASE_URL` | 对话模型的 API 地址 | `https://api.deepseek.com` |
| `LLM_API_KEY` | 对话模型的 API 密钥 | `sk-xxxx` |
| `LLM_MODEL_NAME` | 对话模型的名称 | `deepseek-v4-flash` |
| `EMBEDDING_BASE_URL` | 嵌入模型的 API 地址 | `http://localhost:11434/v1` |
| `EMBEDDING_API_KEY` | 嵌入模型的 API 密钥 | `sk-embedding` |
| `EMBEDDING_MODEL_NAME` | 嵌入模型的名称 | `qwen3-embedding:0.6b` |
| `data_dir` | 知识库文件目录 | `data/cache` |
| `graph_dir` | 知识图谱文件目录 | `data/graph_cache` |

---

## 注意事项

### 生效范围

修改配置后的生效范围取决于配置的使用方式：

```mermaid
flowchart TD
    A[PUT /api/config/{key}] --> B[更新内存中的值]
    B --> C[持久化到 setting.json]
    C --> D{后续请求读取配置}
    D -->|通过 getValue 获取| E[立即生效]
    D -->|已缓存的实例| F[需重启服务生效]

    E --> G[RAG 入库/检索<br/>每次请求读取最新配置]
    E --> H[新建 AgentService<br/>实例时生效]
    F --> I[已创建的 OpenAIOkHttpClient<br/>不会自动更新]
```

| 配置项 | 修改后是否立即生效 | 说明 |
|--------|:-----------------:|------|
| `LLM_BASE_URL` | ❌ | `OpenAIOkHttpClient` 在 `AgentService` 构造函数中初始化，需重启 |
| `LLM_API_KEY` | ❌ | 同上 |
| `LLM_MODEL_NAME` | ✅ | 每次对话请求时通过 `getValue()` 获取 |
| `EMBEDDING_BASE_URL` | ✅ | `RagIngestService` / `RagQueryService` 每次请求读取 |
| `EMBEDDING_API_KEY` | ✅ | 同上 |
| `EMBEDDING_MODEL_NAME` | ✅ | 同上 |
| `data_dir` | ❌ | 数据库连接在启动时初始化，需重启 |
| `graph_dir` | ❌ | 数据库连接在启动时初始化，需重启 |

### 安全建议

- **API 密钥**：`LLM_API_KEY` 和 `EMBEDDING_API_KEY` 属于敏感信息，建议在生产环境中：
  - 添加身份认证（如 Spring Security）
  - 对 API 响应中的密钥进行脱敏处理
  - 限制配置修改接口的访问权限
