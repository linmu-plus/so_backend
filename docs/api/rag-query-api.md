# RAG 检索 API

> 基础路径：`/api/rag`

## 目录

- [1. GET 方式检索](#1-get-方式检索)
- [2. POST 方式检索](#2-post-方式检索)
- [3. 在指定文档内检索](#3-在指定文档内检索)

---

## 1. GET 方式检索

### `GET /api/rag/search`

通过 URL 参数进行简单的向量相似度检索。适用于快速查询场景。

#### 请求参数

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|------|------|:----:|--------|------|
| `q` | String | ✅ | — | 查询文本 |
| `topK` | int | ❌ | 5 | 返回数量（最大 100） |

#### 请求示例

```
GET /api/rag/search?q=测试金字塔&topK=3
```

#### 响应示例

```json
{
    "code": 200,
    "message": "success",
    "data": {
        "query": "测试金字塔",
        "topK": 3,
        "hitCount": 3,
        "hits": [
            {
                "chunkId": 1,
                "docId": 1,
                "fileName": "article.md",
                "chunkIndex": 0,
                "content": "测试金字塔是一种...",
                "contentPreview": "测试金字塔是一种...",
                "distance": 0.1234,
                "similarity": 0.8766
            },
            {
                "chunkId": 2,
                "docId": 1,
                "fileName": "article.md",
                "chunkIndex": 1,
                "content": "在测试金字塔中...",
                "contentPreview": "在测试金字塔中...",
                "distance": 0.2345,
                "similarity": 0.7655
            }
        ]
    }
}
```

#### hits 字段说明

| 字段 | 类型 | 说明 |
|------|------|------|
| `chunkId` | Integer | 文本块 ID |
| `docId` | Integer | 所属文档 ID |
| `fileName` | String | 所属文档文件名 |
| `chunkIndex` | Integer | 块在文档中的顺序（从 0 开始） |
| `content` | String | 完整文本内容 |
| `contentPreview` | String | 内容预览（最多 200 字符） |
| `distance` | Double | 余弦距离（越小越相似） |
| `similarity` | Double | 余弦相似度（越大越相似，范围 [-1, 1]） |

#### 错误响应

| HTTP 状态码 | 说明 | 响应 |
|:-----------:|------|------|
| 400 | 查询文本为空 | `{"code":400,"message":"查询文本 q 不能为空"}` |
| 500 | 检索失败 | `{"code":500,"message":"检索失败: ..."}` |

---

## 2. POST 方式检索

### `POST /api/rag/search`

通过 JSON Body 进行检索。适用于查询文本较长或需要结构化传参的场景。

#### 请求体

| 字段 | 类型 | 必填 | 默认值 | 说明 |
|------|------|:----:|--------|------|
| `query` | String | ✅ | — | 查询文本 |
| `topK` | int | ❌ | 5 | 返回数量（最大 100） |

**Content-Type**: `application/json`

#### 请求示例

```bash
curl -X POST http://localhost:8080/api/rag/search \
  -H "Content-Type: application/json" \
  -d '{"query":"测试金字塔","topK":3}'
```

#### 响应格式

与 [GET 方式检索](#1-get-方式检索) 相同。

---

## 3. 在指定文档内检索

### `GET /api/rag/search/document`

在指定文档范围内进行向量相似度检索。

#### 请求参数

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|------|------|:----:|--------|------|
| `docId` | Integer | ✅ | — | 文档 ID |
| `q` | String | ✅ | — | 查询文本 |
| `topK` | int | ❌ | 5 | 返回数量 |

#### 请求示例

```
GET /api/rag/search/document?docId=1&q=测试金字塔&topK=3
```

#### 响应示例

```json
{
    "code": 200,
    "message": "success",
    "data": {
        "query": "测试金字塔",
        "topK": 3,
        "hitCount": 2,
        "docId": 1,
        "hits": [
            {
                "chunkId": 1,
                "docId": 1,
                "fileName": "article.md",
                "chunkIndex": 0,
                "content": "测试金字塔是一种...",
                "contentPreview": "测试金字塔是一种...",
                "distance": 0.1234,
                "similarity": 0.8766
            }
        ]
    }
}
```

#### 错误响应

| HTTP 状态码 | 说明 | 响应 |
|:-----------:|------|------|
| 400 | 查询文本为空 | `{"code":400,"message":"查询文本 q 不能为空"}` |
| 400 | 文档不存在 | `{"code":400,"message":"文档不存在: docId=999"}` |
| 500 | 检索失败 | `{"code":500,"message":"检索失败: ..."}` |
