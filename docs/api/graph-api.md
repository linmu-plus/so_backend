# 知识图谱 API

> 基础路径：`/api/graph`

## 目录

- [1. 上传文件并构建图谱](#1-上传文件并构建图谱)
- [2. 删除图谱记录](#2-删除图谱记录)
- [3. 查看图谱文档列表](#3-查看图谱文档列表)
- [4. 查询实体列表（节点）](#4-查询实体列表节点)
- [5. 查询关系列表（边）](#5-查询关系列表边)
- [6. 查询邻接节点](#6-查询邻接节点)
- [7. 查找实体间路径](#7-查找实体间路径)
- [错误码汇总](#错误码汇总)

---

## 1. 上传文件并构建图谱

### `POST /api/graph/ingest`

上传文件，由 LLM 自动抽取实体和关系，构建知识图谱。

**处理流程**：

```mermaid
flowchart TD
    A["上传文件"] --> B["校验文件类型/大小"]
    B --> C["转存到 graph_dir 目录"]
    C --> D["按段落拆分文本"]
    D --> E["LLM 抽取实体"]
    E --> F["LLM 抽取关系"]
    F --> G["向量化实体/关系描述和名称"]
    G --> H["持久化到 DuckDB"]
    H --> I["返回构建结果"]
```

#### 请求

| 参数 | 位置 | 类型 | 必填 | 说明 |
|------|------|------|:----:|------|
| `file` | form-data | File | ✅ | 上传的文件（字段名必须为 `file`） |

**Content-Type**: `multipart/form-data`

#### 文件限制

| 限制项 | 值 |
|--------|-----|
| 最大文件大小 | 50 MB |
| 最大内容字符数 | 100,000 |
| 文件名冲突 | 自动加后缀 |

**允许的文件扩展名**：`txt`、`md`、`markdown`、`log`、`java`、`py`、`js`、`ts`、`jsx`、`tsx`、`json`、`xml`、`yaml`、`yml`、`html`、`htm`、`css`、`sql`、`c`、`cpp`、`h`、`hpp`、`go`、`rs`、`sh`、`bat`、`properties`、`conf`、`ini`

#### 请求示例

```bash
curl -F "file=@article.txt" http://localhost:8080/api/graph/ingest
```

#### 响应示例

```json
{
    "code": 200,
    "message": "success",
    "data": {
        "docId": 1,
        "originalName": "article.txt",
        "fileName": "article.txt",
        "storedPath": "D:/data/graph_cache/article.txt",
        "fileSize": 10240,
        "entityCount": 15,
        "relationshipCount": 22
    }
}
```

#### 响应字段说明

| 字段 | 类型 | 说明 |
|------|------|------|
| `data.docId` | Integer | 图谱文档 ID |
| `data.originalName` | String | 原始文件名 |
| `data.fileName` | String | 存储文件名（可能因重名被修改） |
| `data.storedPath` | String | 文件存储的绝对路径 |
| `data.fileSize` | Long | 文件大小（字节） |
| `data.entityCount` | Integer | 抽取的实体数量 |
| `data.relationshipCount` | Integer | 抽取的关系数量 |

#### 错误响应

| HTTP 状态码 | 说明 | 响应 |
|:-----------:|------|------|
| 400 | 文件为空 | `{"code":400,"message":"文件为空"}` |
| 400 | 不支持的文件类型 | `{"code":400,"message":"不支持的文件类型: xxx.exe"}` |
| 400 | 内容超过 10 万字符 | `{"code":400,"message":"文件内容超过 100000 字符限制"}` |
| 413 | 文件过大 | `{"code":413,"message":"文件过大，最大允许 50MB"}` |
| 500 | 构建失败 | `{"code":500,"message":"图谱构建失败: ..."}` |

---

## 2. 删除图谱记录

### `DELETE /api/graph/delete`

按文件路径删除图谱文档及其关联的所有实体和关系（级联删除）。

#### 请求参数

| 参数 | 类型 | 必填 | 说明 |
|------|------|:----:|------|
| `filePath` | String | ✅ | 文件的完整路径（从列表接口获取） |

#### 请求示例

```bash
curl -X DELETE "http://localhost:8080/api/graph/delete?filePath=D:/data/graph_cache/article.txt"
```

#### 响应示例

```json
{
    "code": 200,
    "message": "success",
    "data": {
        "docId": 1,
        "fileName": "article.txt",
        "filePath": "D:/data/graph_cache/article.txt",
        "entityCount": 15
    }
}
```

#### 错误响应

| HTTP 状态码 | 说明 | 响应 |
|:-----------:|------|------|
| 400 | filePath 为空 | `{"code":400,"message":"filePath 参数不能为空"}` |
| 404 | 文档不存在 | `{"code":404,"message":"未找到 filePath 对应的文档"}` |

---

## 3. 查看图谱文档列表

### `GET /api/graph/list`

列出所有已入库的知识图谱文档，含实体数和关系数统计。

#### 请求

无参数。

#### 请求示例

```bash
curl http://localhost:8080/api/graph/list
```

#### 响应示例

```json
{
    "code": 200,
    "message": "success",
    "data": {
        "total": 2,
        "documents": [
            {
                "id": 1,
                "fileName": "article.txt",
                "filePath": "D:/data/graph_cache/article.txt",
                "fileSize": 10240,
                "entityCount": 15,
                "relationshipCount": 22,
                "createdAt": "2026-06-20 10:00:00"
            },
            {
                "id": 2,
                "fileName": "report.md",
                "filePath": "D:/data/graph_cache/report.md",
                "fileSize": 5120,
                "entityCount": 8,
                "relationshipCount": 10,
                "createdAt": "2026-06-20 11:00:00"
            }
        ]
    }
}
```

#### 响应字段说明

| 字段 | 类型 | 说明 |
|------|------|------|
| `data.total` | Integer | 文档总数 |
| `data.documents[].id` | Integer | 文档 ID |
| `data.documents[].fileName` | String | 文件名 |
| `data.documents[].filePath` | String | 文件绝对路径 |
| `data.documents[].fileSize` | Integer | 文件大小（字节） |
| `data.documents[].entityCount` | Integer | 抽取的实体数量 |
| `data.documents[].relationshipCount` | Integer | 抽取的关系数量 |
| `data.documents[].createdAt` | String | 创建时间 |

---

## 4. 查询实体列表（节点）

### `GET /api/graph/entities`

分页查询知识图谱中的实体（节点），支持按文档和类型过滤。

#### 请求参数

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|------|------|:----:|--------|------|
| `page` | int | ❌ | 1 | 页码（从 1 开始） |
| `size` | int | ❌ | 20 | 每页大小（最大 100） |
| `docId` | int | ❌ | null | 按文档 ID 过滤 |
| `type` | String | ❌ | null | 按实体类型过滤（Person、Organization 等） |

#### 请求示例

```
GET /api/graph/entities?page=1&size=20
GET /api/graph/entities?docId=1
GET /api/graph/entities?type=Person&size=10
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
        "nodes": [
            {
                "id": 1,
                "name": "张三",
                "type": "Person",
                "description": "某公司CEO，负责公司战略决策",
                "descriptionEmbedding": null,
                "docId": 1,
                "createdAt": "2026-06-20 10:00:00"
            },
            {
                "id": 2,
                "name": "某科技公司",
                "type": "Organization",
                "description": "一家专注于AI技术的科技公司",
                "descriptionEmbedding": null,
                "docId": 1,
                "createdAt": "2026-06-20 10:00:00"
            }
        ]
    }
}
```

> **注意**：`descriptionEmbedding` 字段在 API 响应中始终为 `null`，向量数据仅用于内部检索。

---

## 5. 查询关系列表（边）

### `GET /api/graph/relationships`

分页查询知识图谱中的关系（边），支持按文档过滤。

#### 请求参数

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|------|------|:----:|--------|------|
| `page` | int | ❌ | 1 | 页码（从 1 开始） |
| `size` | int | ❌ | 20 | 每页大小（最大 100） |
| `docId` | int | ❌ | null | 按文档 ID 过滤 |

#### 请求示例

```
GET /api/graph/relationships?page=1&size=20
GET /api/graph/relationships?docId=1
```

#### 响应示例

```json
{
    "code": 200,
    "message": "success",
    "data": {
        "total": 22,
        "page": 1,
        "size": 20,
        "edges": [
            {
                "id": 1,
                "subjectId": 1,
                "relationType": "works_for",
                "objectId": 2,
                "description": "张三在某科技公司担任CEO",
                "descriptionEmbedding": null,
                "docId": 1,
                "createdAt": "2026-06-20 10:00:00"
            }
        ]
    }
}
```

> **注意**：`descriptionEmbedding` 字段在 API 响应中始终为 `null`，向量数据仅用于内部检索。

---

## 6. 查询邻接节点

### `GET /api/graph/neighbors`

查询指定实体的所有直接邻接节点（一跳邻居），包含出边和入边。用于图谱可视化中的节点展开。

#### 请求参数

| 参数 | 类型 | 必填 | 说明 |
|------|------|:----:|------|
| `entityId` | Integer | ✅ | 中心实体 ID |

#### 请求示例

```
GET /api/graph/neighbors?entityId=5
```

#### 响应示例

```json
{
    "code": 200,
    "message": "success",
    "data": {
        "center": {
            "id": 5,
            "name": "张三",
            "type": "Person",
            "description": "某公司CEO",
            "descriptionEmbedding": null,
            "docId": 1,
            "createdAt": "2026-06-20 10:00:00"
        },
        "neighbors": [
            {
                "neighbor": {
                    "id": 2,
                    "name": "某科技公司",
                    "type": "Organization",
                    "description": "一家AI科技公司",
                    "descriptionEmbedding": null,
                    "docId": 1,
                    "createdAt": "2026-06-20 10:00:00"
                },
                "relationship": {
                    "id": 1,
                    "subjectId": 5,
                    "relationType": "works_for",
                    "objectId": 2,
                    "description": "张三在某科技公司担任CEO",
                    "descriptionEmbedding": null,
                    "docId": 1,
                    "createdAt": "2026-06-20 10:00:00"
                },
                "direction": "outgoing"
            },
            {
                "neighbor": {
                    "id": 8,
                    "name": "某大学",
                    "type": "Organization",
                    "description": null,
                    "descriptionEmbedding": null,
                    "docId": 1,
                    "createdAt": "2026-06-20 10:00:00"
                },
                "relationship": {
                    "id": 3,
                    "subjectId": 8,
                    "relationType": "graduated_from",
                    "objectId": 5,
                    "description": "张三毕业于某大学",
                    "descriptionEmbedding": null,
                    "docId": 1,
                    "createdAt": "2026-06-20 10:00:00"
                },
                "direction": "incoming"
            }
        ]
    }
}
```

#### 响应字段说明

| 字段 | 类型 | 说明 |
|------|------|------|
| `data.center` | Object | 中心实体 |
| `data.neighbors` | Array | 邻居列表 |
| `data.neighbors[].neighbor` | Object | 邻居实体 |
| `data.neighbors[].relationship` | Object | 连接关系 |
| `data.neighbors[].direction` | String | 方向：`"outgoing"`（出边，中心→邻居）或 `"incoming"`（入边，邻居→中心） |

#### 错误响应

| HTTP 状态码 | 说明 | 响应 |
|:-----------:|------|------|
| 400 | entityId 为空 | `{"code":400,"message":"entityId 参数不能为空"}` |
| 404 | 实体不存在 | `{"code":404,"message":"实体不存在: id=999"}` |

---

## 7. 查找实体间路径

### `GET /api/graph/paths`

使用递归图遍历算法，查找两个实体之间的所有路径。支持多跳推理。

#### 请求参数

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|------|------|:----:|--------|------|
| `sourceId` | Integer | ✅ | — | 起始实体 ID |
| `targetId` | Integer | ✅ | — | 目标实体 ID |
| `maxHops` | int | ❌ | 3 | 最大跳数（范围 1~5） |

#### 请求示例

```
GET /api/graph/paths?sourceId=5&targetId=12&maxHops=3
```

#### 响应示例

```json
{
    "code": 200,
    "message": "success",
    "data": {
        "sourceId": 5,
        "targetId": 12,
        "maxHops": 3,
        "pathCount": 1,
        "paths": [
            {
                "hopCount": 2,
                "steps": [
                    {
                        "sourceEntity": {
                            "id": 5,
                            "name": "张三",
                            "type": "Person",
                            "description": "某公司CEO",
                            "descriptionEmbedding": null,
                            "docId": 1,
                            "createdAt": "2026-06-20 10:00:00"
                        },
                        "relationship": {
                            "id": 1,
                            "subjectId": 5,
                            "relationType": "works_for",
                            "objectId": 2,
                            "description": "张三在某科技公司担任CEO",
                            "descriptionEmbedding": null,
                            "docId": 1,
                            "createdAt": "2026-06-20 10:00:00"
                        },
                        "targetEntity": {
                            "id": 2,
                            "name": "某科技公司",
                            "type": "Organization",
                            "description": "一家AI科技公司",
                            "descriptionEmbedding": null,
                            "docId": 1,
                            "createdAt": "2026-06-20 10:00:00"
                        }
                    },
                    {
                        "sourceEntity": {
                            "id": 2,
                            "name": "某科技公司",
                            "type": "Organization",
                            "description": "一家AI科技公司",
                            "descriptionEmbedding": null,
                            "docId": 1,
                            "createdAt": "2026-06-20 10:00:00"
                        },
                        "relationship": {
                            "id": 5,
                            "subjectId": 2,
                            "relationType": "located_in",
                            "objectId": 12,
                            "description": "某科技公司位于北京",
                            "descriptionEmbedding": null,
                            "docId": 1,
                            "createdAt": "2026-06-20 10:00:00"
                        },
                        "targetEntity": {
                            "id": 12,
                            "name": "北京",
                            "type": "Location",
                            "description": "中国首都",
                            "descriptionEmbedding": null,
                            "docId": 1,
                            "createdAt": "2026-06-20 10:00:00"
                        }
                    }
                ]
            }
        ]
    }
}
```

#### 响应字段说明

| 字段 | 类型 | 说明 |
|------|------|------|
| `data.sourceId` | Integer | 起始实体 ID |
| `data.targetId` | Integer | 目标实体 ID |
| `data.maxHops` | Integer | 最大跳数 |
| `data.pathCount` | Integer | 找到的路径数量 |
| `data.paths` | Array | 路径列表 |
| `data.paths[].hopCount` | Integer | 该路径的跳数 |
| `data.paths[].steps` | Array | 路径步骤序列 |
| `data.paths[].steps[].sourceEntity` | Object | 步骤起始实体 |
| `data.paths[].steps[].relationship` | Object | 步骤关系 |
| `data.paths[].steps[].targetEntity` | Object | 步骤目标实体 |

#### 错误响应

| HTTP 状态码 | 说明 | 响应 |
|:-----------:|------|------|
| 400 | sourceId 或 targetId 为空 | `{"code":400,"message":"sourceId 和 targetId 参数不能为空"}` |

---

## 错误码汇总

| HTTP 状态码 | 说明 |
|:-----------:|------|
| 400 | 请求参数错误（文件为空、不支持的类型、参数缺失） |
| 404 | 资源不存在（文档不存在、实体不存在） |
| 413 | 文件过大（超过 50MB） |
| 500 | 服务器内部错误（LLM 调用失败、数据库异常） |