# Second-Order Backend API 文档

> Base URL: `http://localhost:8080`

## 目录

- [概述](#概述)
- [模块架构](#模块架构)
- [API 端点总览](#api-端点总览)
- [通用约定](#通用约定)
- [文档索引](#文档索引)

---

## 概述

Second-Order Backend 是一个基于 Spring Boot 的 AI Agent 后端服务，集成了：

- **Agent 对话**：支持 SSE 流式输出、工具调用、对话记录持久化
- **RAG 知识库**：支持文件入库、文本分块、向量检索
- **知识图谱**：支持实体/关系自动抽取、图查询、路径分析
- **记忆系统**：树形对话结构，支持分支对话和上下文回溯

## 模块架构

```mermaid
graph TB
    subgraph "客户端"
        C[Web / App Client]
    end

    subgraph "API 层"
        AC[AgentController]
        RIC[RagIngestController]
        RQC[RagQueryController]
        GIC[GraphIngestController]
        GQC[GraphQueryController]
        CC[ConfigController]
    end

    subgraph "服务层"
        AS[AgentService<br/>流式对话 + 工具调用]
        MS[MemoryService<br/>会话/消息管理]
        RIS[RagIngestService<br/>文件入库]
        RQS[RagQueryService<br/>向量检索]
        GIS[GraphIngestService<br/>图谱构建]
        GQS[GraphQueryService<br/>图谱查询]
        CL[ConfigLoader<br/>配置管理]
    end

    subgraph "存储层"
        DB[(DuckDB<br/>列式数据库)]
        FS[文件系统<br/>data_dir / graph_dir]
    end

    subgraph "外部服务"
        LLM[LLM API<br/>DeepSeek / OpenAI]
        EM[Embedding API]
    end

    C -->|SSE| AC
    C -->|REST| RIC
    C -->|REST| RQC
    C -->|REST| GIC
    C -->|REST| GQC
    C -->|REST| CC

    AC --> AS
    AC --> MS
    RIC --> RIS
    RQC --> RQS
    GIC --> GIS
    GQC --> GQS
    CC --> CL

    AS --> MS
    AS -->|流式调用| LLM
    MS --> DB

    RIS -->|向量化| EM
    RIS --> DB
    RIS --> FS
    RQS -->|查询向量| EM
    RQS --> DB

    GIS -->|实体抽取| LLM
    GIS -->|关系抽取| LLM
    GIS -->|向量化| EM
    GIS --> DB
    GIS --> FS
    GQS -->|查询向量| EM
    GQS --> DB

    CL --> FS
```

## API 端点总览

### Agent 对话 API (`/api/agent`)

| 方法 | 路径 | 说明 | 文档 |
|------|------|------|------|
| POST | `/api/agent/chat` | 流式对话（SSE） | [agent-api.md](agent-api.md#1-流式对话sse) |
| GET | `/api/agent/tools` | 获取可用工具列表 | [agent-api.md](agent-api.md#2-获取可用工具列表) |
| GET | `/api/agent/conversations` | 列出会话 | [agent-api.md](agent-api.md#3-列出会话) |
| GET | `/api/agent/conversations/{id}` | 获取会话详情 | [agent-api.md](agent-api.md#4-获取会话详情) |
| DELETE | `/api/agent/conversations/{id}` | 删除会话 | [agent-api.md](agent-api.md#5-删除会话) |
| PATCH | `/api/agent/conversations/{id}/title` | 重命名会话 | [agent-api.md](agent-api.md#6-重命名会话) |

### RAG 入库 API (`/api/rag`)

| 方法 | 路径 | 说明 | 文档 |
|------|------|------|------|
| POST | `/api/rag/ingest` | 上传单个文件 | [rag-ingest-api.md](rag-ingest-api.md#1-上传单个文件) |
| POST | `/api/rag/ingest/batch` | 批量上传文件 | [rag-ingest-api.md](rag-ingest-api.md#2-批量上传文件) |
| GET | `/api/rag/list` | 查询文档列表 | [rag-ingest-api.md](rag-ingest-api.md#3-查询文档列表) |
| POST | `/api/rag/ingest/delete` | 删除文档 | [rag-ingest-api.md](rag-ingest-api.md#4-删除文档) |
| GET | `/api/rag/info` | 获取文档信息 | [rag-ingest-api.md](rag-ingest-api.md#5-获取文档信息) |
| GET | `/api/rag/config` | 查看配置 | [rag-ingest-api.md](rag-ingest-api.md#6-查看配置) |
| GET | `/api/rag/health` | 健康检查 | [rag-ingest-api.md](rag-ingest-api.md#7-健康检查) |

### RAG 检索 API (`/api/rag`)

| 方法 | 路径 | 说明 | 文档 |
|------|------|------|------|
| GET | `/api/rag/search` | GET 方式检索 | [rag-query-api.md](rag-query-api.md#1-get-方式检索) |
| POST | `/api/rag/search` | POST 方式检索 | [rag-query-api.md](rag-query-api.md#2-post-方式检索) |
| GET | `/api/rag/search/document` | 指定文档内检索 | [rag-query-api.md](rag-query-api.md#3-在指定文档内检索) |

### 配置管理 API (`/api/config`)

| 方法 | 路径 | 说明 | 文档 |
|------|------|------|------|
| GET | `/api/config` | 获取所有配置项 | [config-api.md](config-api.md#1-获取所有配置项) |
| GET | `/api/config/{key}` | 获取指定配置项 | [config-api.md](config-api.md#2-获取指定配置项) |
| PUT | `/api/config/{key}` | 修改指定配置项的值 | [config-api.md](config-api.md#3-修改指定配置项的值) |

### 知识图谱 API (`/api/graph`)

| 方法 | 路径 | 说明 | 文档 |
|------|------|------|------|
| POST | `/api/graph/ingest` | 上传文件并构建图谱 | [graph-api.md](graph-api.md#1-上传文件并构建图谱) |
| DELETE | `/api/graph/delete` | 删除图谱记录 | [graph-api.md](graph-api.md#2-删除图谱记录) |
| GET | `/api/graph/list` | 查看图谱文档列表 | [graph-api.md](graph-api.md#3-查看图谱文档列表) |
| GET | `/api/graph/entities` | 查询实体列表（节点） | [graph-api.md](graph-api.md#4-查询实体列表节点) |
| GET | `/api/graph/relationships` | 查询关系列表（边） | [graph-api.md](graph-api.md#5-查询关系列表边) |
| GET | `/api/graph/neighbors` | 查询邻接节点 | [graph-api.md](graph-api.md#6-查询邻接节点) |
| GET | `/api/graph/paths` | 查找实体间路径 | [graph-api.md](graph-api.md#7-查找实体间路径) |

## 通用约定

### 请求

- **Content-Type**：`application/json`（除文件上传为 `multipart/form-data`）
- **字符编码**：UTF-8

### 响应格式

REST API 统一使用以下 JSON 结构：

```json
{
    "code": 200,
    "message": "success",
    "data": { ... }
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `code` | int | HTTP 状态码 |
| `message` | String | 状态描述 |
| `data` | Object | 响应数据（可选） |

### 错误响应

```json
{
    "code": 400,
    "message": "错误描述"
}
```

常见错误码：

| HTTP 状态码 | 说明 |
|:-----------:|------|
| 400 | 请求参数错误 |
| 404 | 资源不存在 |
| 413 | 文件过大 |
| 500 | 服务器内部错误 |

### SSE 事件格式

`POST /api/agent/chat` 返回 `text/event-stream`，每个事件格式如下：

```
event: <事件名>
data: <JSON 数据>

```

---

## 文档索引

| 文档 | 说明 |
|------|------|
| [agent-api.md](agent-api.md) | Agent 对话 API（流式对话、工具列表、会话管理） |
| [rag-ingest-api.md](rag-ingest-api.md) | RAG 入库 API（文件上传、文档管理） |
| [rag-query-api.md](rag-query-api.md) | RAG 检索 API（向量相似度检索） |
| [graph-api.md](graph-api.md) | 知识图谱 API（图谱构建、实体关系查询、路径分析） |
| [config-api.md](config-api.md) | 配置管理 API（查看、修改系统配置） |
| [data-models.md](data-models.md) | 数据模型（Conversation、Turn、Message、GraphEntity 等） |
