# RAG 入库 API

> 基础路径：`/api/rag`

## 目录

- [1. 上传单个文件](#1-上传单个文件)
- [2. 批量上传文件](#2-批量上传文件)
- [3. 查询文档列表](#3-查询文档列表)
- [4. 删除文档](#4-删除文档)
- [5. 获取文档信息](#5-获取文档信息)
- [6. 查看配置](#6-查看配置)
- [7. 健康检查](#7-健康检查)

---

## 1. 上传单个文件

### `POST /api/rag/ingest`

上传文件并完成入库流程（解析 → 分块 → 向量化 → 持久化）。

#### 请求

| 参数 | 位置 | 类型 | 必填 | 说明 |
|------|------|------|:----:|------|
| `file` | form-data | File | ✅ | 上传的文件（字段名必须为 `file`） |

**Content-Type**: `multipart/form-data`

#### 文件限制

| 限制项 | 值 |
|--------|-----|
| 最大文件大小 | 50 MB |
| 文件名冲突 | 自动加后缀（`test.txt` → `test_1.txt`） |

**允许的文件扩展名**：

| 类别 | 扩展名 |
|------|--------|
| 文本 | `txt`, `md`, `markdown`, `log` |
| 代码 | `java`, `py`, `js`, `ts`, `jsx`, `tsx`, `c`, `cpp`, `h`, `hpp`, `go`, `rs`, `sh`, `bat` |
| 配置 | `json`, `xml`, `yaml`, `yml`, `properties`, `conf`, `ini` |
| 标记 | `html`, `htm`, `css`, `sql` |

#### 请求示例

```bash
curl -F "file=@article.md" http://localhost:8080/api/rag/ingest
```

#### 响应示例

```json
{
    "code": 200,
    "message": "success",
    "data": {
        "docId": 1,
        "originalName": "article.md",
        "fileName": "article.md",
        "storedPath": "/data/article.md",
        "fileSize": 10240
    }
}
```

#### 错误响应

| HTTP 状态码 | 说明 | 响应 |
|:-----------:|------|------|
| 400 | 文件为空 | `{"code":400,"message":"文件为空"}` |
| 400 | 不支持的文件类型 | `{"code":400,"message":"不支持的文件类型: xxx.exe"}` |
| 413 | 文件过大 | `{"code":413,"message":"文件过大，最大允许 50MB"}` |
| 500 | 入库失败 | `{"code":500,"message":"入库失败: ..."}` |

---

## 2. 批量上传文件

### `POST /api/rag/ingest/batch`

批量上传多个文件并入库。

#### 请求

| 参数 | 位置 | 类型 | 必填 | 说明 |
|------|------|------|:----:|------|
| `files` | form-data | File[] | ✅ | 多个文件（字段名必须为 `files`） |

**Content-Type**: `multipart/form-data`

#### 请求示例

```bash
curl -F "files=@a.txt" -F "files=@b.md" http://localhost:8080/api/rag/ingest/batch
```

#### 响应示例

```json
{
    "code": 200,
    "message": "batch processed",
    "total": 2,
    "successCount": 2,
    "failCount": 0,
    "results": [
        {
            "originalName": "a.txt",
            "success": true,
            "docId": 1,
            "fileName": "a.txt",
            "storedPath": "/data/a.txt"
        },
        {
            "originalName": "b.md",
            "success": true,
            "docId": 2,
            "fileName": "b.md",
            "storedPath": "/data/b.md"
        }
    ]
}
```

---

## 3. 查询文档列表

### `GET /api/rag/list`

分页查询所有已入库文档，支持按文件类型过滤。

#### 请求参数

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|------|------|:----:|--------|------|
| `page` | int | ❌ | 1 | 页码（从 1 开始） |
| `size` | int | ❌ | 20 | 每页大小（最大 100） |
| `fileExt` | String | ❌ | null | 按文件扩展名过滤（如 `md`、`txt`） |

#### 请求示例

```
GET /api/rag/list?page=1&size=10
GET /api/rag/list?fileExt=md&size=5
```

#### 响应示例

```json
{
    "code": 200,
    "message": "success",
    "data": {
        "total": 15,
        "page": 1,
        "size": 20,
        "totalPages": 1,
        "fileExt": null,
        "items": [
            {
                "id": 1,
                "fileName": "article.md",
                "filePath": "/data/article.md",
                "fileSize": 10240,
                "createdAt": "2026-06-18 10:00:00"
            }
        ]
    }
}
```

---

## 4. 删除文档

### `POST /api/rag/ingest/delete`

根据 docId 删除入库记录，可选择同时删除磁盘文件。

#### 请求

支持两种传参方式：

**方式一：JSON Body**

| 字段 | 类型 | 必填 | 默认值 | 说明 |
|------|------|:----:|--------|------|
| `docId` | Integer | ✅ | — | 文档 ID |
| `deleteFile` | Boolean | ❌ | false | 是否同时删除磁盘文件 |

**方式二：URL 参数**

```
POST /api/rag/ingest/delete?docId=1&deleteFile=true
```

> Body 参数优先于 URL 参数。

#### 请求示例

```bash
curl -X POST http://localhost:8080/api/rag/ingest/delete \
  -H "Content-Type: application/json" \
  -d '{"docId": 1, "deleteFile": false}'
```

#### 响应示例

```json
{
    "code": 200,
    "message": "success",
    "data": {
        "docId": 1,
        "fileName": "article.md",
        "filePath": "/data/article.md",
        "chunkCount": 5,
        "fileDeleted": false
    }
}
```

#### 错误响应

| HTTP 状态码 | 说明 | 响应 |
|:-----------:|------|------|
| 400 | docId 无效 | `{"code":400,"message":"docId 不能为空且必须大于 0"}` |
| 404 | 文档不存在 | `{"code":404,"message":"文档不存在: docId=999"}` |

---

## 5. 获取文档信息

### `GET /api/rag/info`

根据 docId 获取文档详细信息。

#### 请求参数

| 参数 | 类型 | 必填 | 说明 |
|------|------|:----:|------|
| `docId` | Integer | ✅ | 文档 ID |

#### 请求示例

```
GET /api/rag/info?docId=1
```

#### 响应示例

```json
{
    "code": 200,
    "data": {
        "id": 1,
        "fileName": "article.md",
        "filePath": "/data/article.md",
        "fileSize": 10240,
        "createdAt": "2026-06-18 10:00:00"
    }
}
```

#### 错误响应

| HTTP 状态码 | 说明 | 响应 |
|:-----------:|------|------|
| 400 | docId 无效 | `{"code":400,"message":"docId 无效"}` |
| 404 | 文档不存在 | `{"code":404,"message":"文档不存在"}` |

---

## 6. 查看配置

### `GET /api/rag/config`

查看当前 RAG 配置信息（数据目录等）。

#### 响应示例

```json
{
    "code": 200,
    "dataDir": "/data",
    "exists": true
}
```

---

## 7. 健康检查

### `GET /api/rag/health`

检查 RAG 入库服务是否正常运行。

#### 响应示例

```json
{
    "code": 200,
    "status": "UP",
    "service": "rag-ingest"
}
```
