# 数据模型

本文档描述系统核心数据模型及其关系。

## 目录

- [1. 模型关系图](#1-模型关系图)
- [2. 会话模型（Conversation）](#2-会话模型conversation)
- [3. 对话节点模型（Turn）](#3-对话节点模型turn)
- [4. 消息模型（Message）](#4-消息模型message)
- [5. 文档模型（Document）](#5-文档模型document)
- [6. 文本块模型（Chunk）](#6-文本块模型chunk)
- [7. 检索结果模型（SearchHit）](#7-检索结果模型searchhit)
- [8. 图谱实体模型（GraphEntity）](#8-图谱实体模型graphentity)
- [9. 图谱关系模型（GraphRelationship）](#9-图谱关系模型graphrelationship)
- [10. 图谱文档模型（GraphDocument）](#10-图谱文档模型graphdocument)
- [11. 邻接查询模型（NeighborResult）](#11-邻接查询模型neighborresult)
- [12. 路径查询模型（GraphPath）](#12-路径查询模型graphpath)

---

## 1. 模型关系图

```mermaid
erDiagram
    Conversation ||--o{ Turn : "包含"
    Turn ||--o{ Message : "包含"
    Document ||--o{ Chunk : "分块"
    Chunk ||--|| ChunkSearchResult : "检索"
    ChunkSearchResult ||--|| SearchHit : "转换"

    Conversation {
        int id PK
        int currentLeafTurnId
        string title
        string ownerId
        string metadata
        bigint createdAt
        bigint updatedAt
    }

    Turn {
        int id PK
        int conversationId FK
        int parentTurnId FK
        int branchIndex
        int depth
        string summary
        bigint createdAt
    }

    Message {
        int id PK
        int turnId FK
        string role
        string content
        string reasoningContent
        string toolName
        string toolCallId
        string toolCallsJson
        int turnSequence
        int promptTokens
        int completionTokens
        string modelName
        bigint createdAt
    }

    Document {
        int id PK
        string fileName
        string filePath
        int fileSize
        string createdAt
    }

    Chunk {
        int id PK
        int docId FK
        int chunkIndex
        string content
        binary embedding
    }
```

---

## 2. 会话模型（Conversation）

对应 `conversations` 表。表示一段完整的对话上下文。

| 字段 | 类型 | 说明 |
|------|------|------|
| `id` | Integer | 会话唯一标识（自增主键） |
| `currentLeafTurnId` | Integer | 当前激活的叶子节点 turn ID。新消息会添加到此 turn 之后 |
| `title` | String | 会话标题 |
| `ownerId` | String | 所属用户 ID（预留多用户支持） |
| `metadata` | String | 元数据 JSON 字符串（模型、温度等配置） |
| `createdAt` | Long | 创建时间（毫秒时间戳） |
| `updatedAt` | Long | 最后更新时间（毫秒时间戳） |

---

## 3. 对话节点模型（Turn）

对应 `turns` 表。对话树的一个节点，支持分支对话。

```mermaid
graph TD
    T1["Turn 1 (root)\ndepth=0"] --> T2["Turn 2\ndepth=1"]
    T1 --> T3["Turn 3\ndepth=1\n(branch)"]
    T2 --> T4["Turn 4\ndepth=2"]
    T2 --> T5["Turn 5\ndepth=2\n(branch)"]
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `id` | Integer | 节点唯一标识（自增主键） |
| `conversationId` | Integer | 所属会话 ID |
| `parentTurnId` | Integer | 父节点 ID（NULL 表示根节点） |
| `branchIndex` | Integer | 兄弟节点序号（同一父节点下从 0 开始） |
| `depth` | Integer | 树深度（根节点 = 0） |
| `summary` | String | 轮次摘要 |
| `createdAt` | Long | 创建时间（毫秒时间戳） |

---

## 4. 消息模型（Message）

对应 `messages` 表。对话的基本单位，一个 turn 可包含多条消息。

```mermaid
sequenceDiagram
    participant U as User
    participant A as Assistant
    participant T as Tool

    U->>A: 1. user 消息
    A->>T: 2. assistant 消息（含 tool_calls_json）
    T->>A: 3. tool 消息（含 tool_call_id）
    A->>U: 4. assistant 消息（最终回答）
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `id` | Integer | 消息唯一标识（自增主键） |
| `turnId` | Integer | 所属 turn ID |
| `role` | String | 消息角色：`user` / `assistant` / `tool` / `system` |
| `content` | String | 文本内容 |
| `reasoningContent` | String | 思维链内容（推理模型专用，如 DeepSeek-R1） |
| `toolName` | String | 工具名称（assistant 调用工具时填写） |
| `toolCallId` | String | 工具调用 ID（tool 角色必填） |
| `toolCallsJson` | String | 工具调用列表 JSON（仅 assistant 角色） |
| `turnSequence` | Integer | turn 内消息顺序（从 0 开始） |
| `promptTokens` | Integer | 输入 token 数 |
| `completionTokens` | Integer | 输出 token 数 |
| `modelName` | String | 使用的模型名称 |
| `createdAt` | Long | 创建时间（毫秒时间戳） |

### toolCallsJson 格式

```json
[
    {
        "id": "call_abc123",
        "name": "GetWeather",
        "arguments": "{\"city\":\"北京\"}"
    }
]
```

---

## 5. 文档模型（Document）

对应 `documents` 表。RAG 入库后的文档记录。

| 字段 | 类型 | 说明 |
|------|------|------|
| `id` | Integer | 文档唯一标识（自增主键） |
| `fileName` | String | 文件名 |
| `filePath` | String | 文件存储路径 |
| `fileSize` | Integer | 文件大小（字节） |
| `createdAt` | String | 创建时间 |

---

## 6. 文本块模型（Chunk）

对应 `chunks` 表。文档分块后的文本片段，包含向量嵌入。

| 字段 | 类型 | 说明 |
|------|------|------|
| `id` | Integer | 文本块唯一标识（自增主键） |
| `docId` | Integer | 所属文档 ID |
| `chunkIndex` | Integer | 块在文档中的顺序（从 0 开始） |
| `content` | String | 文本内容 |
| `embedding` | byte[] | 向量嵌入（二进制存储） |

---

## 7. 检索结果模型（SearchHit）

检索 API 返回的 DTO，在 `ChunkSearchResult` 基础上附加业务字段。

| 字段 | 类型 | 说明 |
|------|------|------|
| `chunkId` | Integer | 文本块 ID |
| `docId` | Integer | 所属文档 ID |
| `fileName` | String | 所属文档文件名 |
| `chunkIndex` | Integer | 块在文档中的顺序 |
| `content` | String | 完整文本内容 |
| `contentPreview` | String | 内容预览（最多 200 字符） |
| `distance` | Double | 余弦距离（越小越相似） |
| `similarity` | Double | 余弦相似度（越大越相似，范围 [-1, 1]） |

---

## 8. 图谱实体模型（GraphEntity）

对应 `graph_entities` 表。知识图谱中的实体（节点）。

| 字段 | 类型 | 说明 |
|------|------|------|
| `id` | Integer | 实体唯一标识（自增主键） |
| `name` | String | 实体名称 |
| `type` | String | 实体类型（Person、Organization、Location、Event、Concept、Artifact、NaturalObject、Organism） |
| `description` | String | 实体描述 |
| `descriptionEmbedding` | float[] | 描述向量嵌入（1024 维，API 返回时已清除，减少传输开销） |
| `nameEmbedding` | float[] | 名称向量嵌入（1024 维，API 返回时已清除。用于按名称搜索实体，解决描述中不包含名称时的搜索遗漏问题） |
| `docId` | Integer | 来源文档 ID |
| `createdAt` | String | 创建时间 |

**实体类型**：

| 类型 | 说明 |
|------|------|
| `Person` | 人物 |
| `Organization` | 组织 |
| `Location` | 地点 |
| `Event` | 事件 |
| `Concept` | 概念 |
| `Artifact` | 人工制品 |
| `NaturalObject` | 自然物体 |
| `Organism` | 有机体 |

---

## 9. 图谱关系模型（GraphRelationship）

对应 `graph_relationships` 表。知识图谱中的关系（边），连接两个实体。

| 字段 | 类型 | 说明 |
|------|------|------|
| `id` | Integer | 关系唯一标识（自增主键） |
| `subjectId` | Integer | 主体实体 ID（源节点） |
| `relationType` | String | 关系类型（如 `works_for`、`located_in`、`part_of` 等） |
| `objectId` | Integer | 客体实体 ID（目标节点） |
| `description` | String | 关系描述 |
| `descriptionEmbedding` | float[] | 描述向量嵌入（1024 维，API 返回时已清除） |
| `relationNameEmbedding` | float[] | 关系类型名称向量嵌入（1024 维，API 返回时已清除。用于按关系名称搜索，如搜索"工作于"可匹配 WORKS_AT） |
| `docId` | Integer | 来源文档 ID |
| `createdAt` | String | 创建时间 |

---

## 10. 图谱文档模型（GraphDocument）

对应 `graph_documents` 表。知识图谱入库文档的元信息记录。

| 字段 | 类型 | 说明 |
|------|------|------|
| `id` | Integer | 文档唯一标识（自增主键） |
| `fileName` | String | 文件名 |
| `filePath` | String | 文件存储路径 |
| `fileSize` | Integer | 文件大小（字节） |
| `contentLength` | Integer | 文档内容字符数 |
| `entityCount` | Integer | 抽取的实体数量 |
| `relationshipCount` | Integer | 抽取的关系数量 |
| `createdAt` | String | 创建时间 |

---

## 11. 邻接查询模型（NeighborResult）

`GET /api/graph/neighbors` 的响应 DTO，包含中心实体及其邻居。

| 字段 | 类型 | 说明 |
|------|------|------|
| `center` | GraphEntity | 中心实体 |
| `neighbors` | NeighborInfo[] | 邻居列表 |

**NeighborInfo**：

| 字段 | 类型 | 说明 |
|------|------|------|
| `neighbor` | GraphEntity | 邻居实体 |
| `relationship` | GraphRelationship | 连接关系 |
| `direction` | String | 方向：`"outgoing"`（出边）或 `"incoming"`（入边） |

---

## 12. 路径查询模型（GraphPath）

`GET /api/graph/paths` 的响应 DTO，表示两个实体间的一条路径。

| 字段 | 类型 | 说明 |
|------|------|------|
| `hopCount` | Integer | 跳数（路径长度） |
| `steps` | PathStep[] | 路径步骤序列 |

**PathStep**（单步）：

| 字段 | 类型 | 说明 |
|------|------|------|
| `sourceEntity` | GraphEntity | 起始实体 |
| `relationship` | GraphRelationship | 连接关系 |
| `targetEntity` | GraphEntity | 目标实体 |
