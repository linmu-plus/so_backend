# Agent 对话 API

> 基础路径：`/api/agent`

## 目录

- [1. 流式对话（SSE）](#1-流式对话sse)
- [2. 获取可用工具列表](#2-获取可用工具列表)
- [3. 列出会话](#3-列出会话)
- [4. 获取会话详情](#4-获取会话详情)
- [5. 删除会话](#5-删除会话)
- [6. 重命名会话](#6-重命名会话)

---

## 1. 流式对话（SSE）

### `POST /api/agent/chat`

发起一次 Agent 对话。服务端通过 SSE（Server-Sent Events）流式推送 LLM 响应，支持文本增量、工具调用、思维链输出。

#### 请求

| 字段 | 类型 | 必填 | 默认值 | 说明 |
|------|------|:----:|--------|------|
| `message` | String | ✅ | — | 用户消息内容 |
| `conversationId` | Integer | ❌ | null | 会话 ID。为空时创建新会话 |
| `parentTurnId` | Integer | ❌ | null | 父轮次 ID。指定从哪个 turn 继续对话（创建分支） |
| `model` | String | ❌ | 配置默认值 | 模型名称（如 `deepseek-chat`） |
| `systemPrompt` | String | ❌ | 内置默认 | 系统提示词 |
| `ownerId` | String | ❌ | null | 用户 ID（多用户场景预留） |
| `maxToolRounds` | Integer | ❌ | 5 | 最大工具调用轮次 |
| `thinkingMode` | Boolean | ❌ | false | 思考模式开关 |
| `reasoningEffort` | String | ❌ | "high" | 思考强度（`high` / `max`） |
| `debug` | Boolean | ❌ | false | 调试开关，开启后在 LLM 调用前推送构建的上下文 |

#### 对话模式

```mermaid
flowchart TD
    A["收到请求"] --> B{"conversationId?"}
    B -->|null| C["新建会话\n创建根 turn"]
    B -->|指定| D{"parentTurnId?"}
    D -->|null| E["末尾追加\n在 current_leaf_turn_id 下创建子 turn"]
    D -->|指定| F["分支对话\n在指定 turn 下创建子 turn"]
    C --> G["构建上下文\nsystem + 祖先链 + 当前消息"]
    E --> G
    F --> G
    G --> H["调用 LLM\n流式推送响应"]
```

#### 请求示例

```json
// 新建会话
{
    "message": "北京今天天气怎么样？"
}

// 继续已有会话（末尾追加）
{
    "message": "那上海呢？",
    "conversationId": 1
}

// 从指定轮次继续（创建分支）
{
    "message": "换个角度思考",
    "conversationId": 1,
    "parentTurnId": 3
}

// 开启思考模式
{
    "message": "解这道数学题",
    "thinkingMode": true,
    "reasoningEffort": "max"
}

// 调试模式（查看构建好的上下文）
{
    "message": "继续",
    "conversationId": 1,
    "parentTurnId": 3,
    "debug": true
}
```

#### 响应

返回 `text/event-stream`（SSE 流），包含以下事件类型：

| 事件名 | 触发时机 | 数据格式 |
|--------|----------|----------|
| `conversation_created` | 新建会话时 | `{"conversationId": 1}` |
| `debug_context` | 调试模式，LLM 调用前 | `{"mode":"ancestor_chain","messages":[...]}` |
| `text_delta` | 文本增量 | `{"content":"让我"}` |
| `reasoning_delta` | 思维链增量（思考模式） | `{"content":"嗯，这个问题..."}` |
| `tool_call` | LLM 请求工具调用 | `{"id":"call_xxx","name":"GetWeather","arguments":"{\"city\":\"北京\"}"}` |
| `tool_result` | 工具执行完成 | `{"id":"call_xxx","name":"GetWeather","result":"晴天，25°C"}` |
| `done` | 循环结束 | `{"conversationId":1,"turnId":1,"totalRounds":2}` |
| `error` | 发生错误 | `{"message":"错误描述"}` |

#### SSE 事件流示例

```
event: conversation_created
data: {"conversationId":1}

event: text_delta
data: {"content":"让我"}

event: text_delta
data: {"content":"查一下"}

event: tool_call
data: {"id":"call_abc","name":"GetWeather","arguments":"{\"city\":\"北京\"}"}

event: tool_result
data: {"id":"call_abc","name":"GetWeather","result":"晴天，25°C"}

event: text_delta
data: {"content":"北京今天晴天，温度25°C"}

event: done
data: {"conversationId":1,"turnId":1,"totalRounds":2}
```

#### 调试模式

当 `debug: true` 时，在 LLM 调用前会先推送 `debug_context` 事件：

```json
{
    "mode": "ancestor_chain",
    "conversationId": 7,
    "anchorTurnId": 21,
    "messageCount": 14,
    "messages": [
        {"role": "system", "content": "你是一个 AI 助手..."},
        {"role": "user", "content": "你好，我叫小明"},
        {"role": "assistant", "content": "你好！😊"},
        {"role": "user", "content": "列出我们的对话记录"}
    ]
}
```

| 字段 | 说明 |
|------|------|
| `mode` | 上下文加载模式：`new_conversation`（新会话）或 `ancestor_chain`（祖先链） |
| `conversationId` | 会话 ID |
| `anchorTurnId` | 锚点 turn ID（上下文加载的终点） |
| `messageCount` | 消息总数 |
| `messages` | 构建好的消息列表（含 system + 历史 + 当前用户消息） |

#### 上下文构建逻辑

```mermaid
flowchart LR
    A["1. System Prompt"] --> B["2. 祖先链历史消息\nroot → anchorTurnId"]
    B --> C["3. 当前用户消息"]
    C --> D["发送给 LLM"]
```

- **System Prompt**：每次请求都添加（不持久化到数据库）
- **祖先链历史**：从根 turn 到锚点 turn 的所有消息（递归 CTE 查询）
- **当前用户消息**：手动添加到列表末尾

#### 错误响应

| HTTP 状态码 | 场景 | 响应 |
|:-----------:|------|------|
| 200 (SSE error) | Agent 循环异常 | `event: error\ndata: {"message":"..."}` |

#### 客户端消费示例

```javascript
// 使用 fetch + ReadableStream 消费 SSE
const response = await fetch('/api/agent/chat', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ message: '你好', conversationId: 1 })
});

const reader = response.body.getReader();
const decoder = new TextDecoder();
let buffer = '';

while (true) {
    const { done, value } = await reader.read();
    if (done) break;

    buffer += decoder.decode(value, { stream: true });
    const lines = buffer.split('\n');
    buffer = lines.pop(); // 保留不完整的行

    for (const line of lines) {
        if (line.startsWith('event: ')) {
            const eventName = line.slice(7);
            // 处理事件...
        }
        if (line.startsWith('data: ')) {
            const data = JSON.parse(line.slice(6));
            // 处理数据...
        }
    }
}
```

---

## 2. 获取可用工具列表

### `GET /api/agent/tools`

返回当前 Agent 支持的所有工具定义，包括工具名称、描述和参数格式（JSON Schema）。前端可用于展示可用能力、生成工具调用 UI 等。

#### 请求

无参数。

#### 请求示例

```
GET /api/agent/tools
```

#### 响应示例

```json
{
    "data": [
        {
            "name": "GetWeather",
            "description": "获取指定城市的天气信息",
            "parameters": {
                "type": "object",
                "properties": {
                    "city": {
                        "type": "string",
                        "description": "城市名称，如'北京'、'上海'"
                    }
                },
                "required": ["city"]
            }
        },
        {
            "name": "Calculator",
            "description": "执行基本的数学计算",
            "parameters": {
                "type": "object",
                "properties": {
                    "operand1": {"type": "number", "description": "第一个操作数"},
                    "operand2": {"type": "number", "description": "第二个操作数"},
                    "operator": {"type": "string", "description": "运算符：add(加)、subtract(减)、multiply(乘)、divide(除)"}
                },
                "required": ["operand1", "operand2", "operator"]
            }
        },
        {
            "name": "GetTime",
            "description": "获取当前时间",
            "parameters": {
                "type": "object",
                "properties": {
                    "timezone": {"type": "string", "description": "时区，如'Asia/Shanghai'，默认为系统时区"}
                }
            }
        },
        {
            "name": "GetLocation",
            "description": "获取当前位置信息",
            "parameters": {
                "type": "object",
                "properties": {
                    "placeholder": {"type": "string", "description": "占位参数，实际执行时不使用"}
                }
            }
        },
        {
            "name": "KnowledgeSearch",
            "description": "在知识库中检索与查询文本最相关的文档片段。当用户询问知识库中的内容（如已上传的文档、资料等）时使用此工具。传入自然语言查询文本，返回最相关的文档片段及其来源信息。",
            "parameters": {
                "type": "object",
                "properties": {
                    "query": {"type": "string", "description": "查询文本，用自然语言描述要检索的内容"},
                    "topK": {"type": "integer", "description": "返回结果数量，默认5，建议3~10"}
                },
                "required": ["query"]
            }
        },
        {
            "name": "SearchGraphEntities",
            "description": "在知识图谱中搜索与查询文本语义最相近的实体...",
            "parameters": {
                "type": "object",
                "properties": {
                    "query": {"type": "string", "description": "查询文本，用自然语言描述要搜索的实体"},
                    "type": {"type": "string", "description": "实体类型过滤（如 Person、Organization），不传则搜索全部类型"},
                    "limit": {"type": "integer", "description": "返回结果数量，默认5，建议3~10"}
                },
                "required": ["query"]
            }
        },
        {
            "name": "ListGraphEntities",
            "description": "列出知识图谱中指定类型的所有实体...",
            "parameters": {
                "type": "object",
                "properties": {
                    "type": {"type": "string", "description": "实体类型（如 Person、Organization），必填"},
                    "limit": {"type": "integer", "description": "返回数量上限，默认20，最大200"}
                },
                "required": ["type"]
            }
        },
        {
            "name": "SearchGraphRelations",
            "description": "在知识图谱中搜索与查询文本语义最相近的关系...",
            "parameters": {
                "type": "object",
                "properties": {
                    "query": {"type": "string", "description": "查询文本，用自然语言描述要搜索的关系类型或语义"},
                    "limit": {"type": "integer", "description": "返回结果数量，默认5，建议3~10"}
                },
                "required": ["query"]
            }
        },
        {
            "name": "GetGraphNeighbors",
            "description": "查询知识图谱中指定实体的所有邻接节点...",
            "parameters": {
                "type": "object",
                "properties": {
                    "entityId": {"type": "integer", "description": "中心实体 ID"}
                },
                "required": ["entityId"]
            }
        },
        {
            "name": "FindGraphPaths",
            "description": "在知识图谱中查找两个实体之间的所有路径...",
            "parameters": {
                "type": "object",
                "properties": {
                    "sourceId": {"type": "integer", "description": "起始实体 ID"},
                    "targetId": {"type": "integer", "description": "目标实体 ID"},
                    "maxHops": {"type": "integer", "description": "最大跳数，默认3，范围1~5"}
                },
                "required": ["sourceId", "targetId"]
            }
        }
    ]
}
```

#### 响应字段说明

| 字段 | 类型 | 说明 |
|------|------|------|
| `data` | Array | 工具列表 |
| `data[].name` | String | 工具名称（LLM 调用时使用） |
| `data[].description` | String | 工具描述（LLM 据此判断是否调用） |
| `data[].parameters` | Object | JSON Schema 格式的参数定义 |
| `data[].parameters.type` | String | 固定为 `"object"` |
| `data[].parameters.properties` | Object | 参数属性映射（参数名 → {type, description}） |
| `data[].parameters.required` | String[] | 必填参数名列表（无则省略） |

#### 当前可用工具

| 工具名 | 说明 | 参数 |
|--------|------|------|
| `GetWeather` | 获取城市天气 | `city` (必填) |
| `Calculator` | 数学计算 | `operand1`, `operand2`, `operator` (均必填) |
| `GetTime` | 获取当前时间 | `timezone` (可选) |
| `GetLocation` | 获取当前位置 | `placeholder` (占位) |
| `KnowledgeSearch` | 知识库检索（RAG） | `query` (必填), `topK` (可选) |
| `SearchGraphEntities` | 图谱实体向量搜索 | `query` (必填), `type` (可选), `limit` (可选) |
| `ListGraphEntities` | 按类型列出图谱实体 | `type` (必填), `limit` (可选) |
| `SearchGraphRelations` | 图谱关系名称+描述联合搜索 | `query` (必填), `limit` (可选) |
| `GetGraphNeighbors` | 查询实体邻接节点 | `entityId` (必填) |
| `FindGraphPaths` | 查找两实体间路径 | `sourceId` (必填), `targetId` (必填), `maxHops` (可选) |

---

## 3. 列出会话

### `GET /api/agent/conversations`

分页列出最近的会话。

#### 请求参数

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|------|------|:----:|--------|------|
| `page` | int | ❌ | 1 | 页码（从 1 开始） |
| `size` | int | ❌ | 20 | 每页大小 |
| `ownerId` | String | ❌ | null | 按用户 ID 过滤 |

#### 请求示例

```
GET /api/agent/conversations?page=1&size=10
GET /api/agent/conversations?ownerId=user123&size=5
```

#### 响应示例

```json
{
    "data": [
        {
            "id": 1,
            "currentLeafTurnId": 5,
            "title": "天气查询",
            "ownerId": null,
            "metadata": null,
            "createdAt": 1718700000000,
            "updatedAt": 1718700600000
        },
        {
            "id": 2,
            "currentLeafTurnId": 8,
            "title": "数学计算",
            "ownerId": null,
            "metadata": null,
            "createdAt": 1718600000000,
            "updatedAt": 1718600600000
        }
    ],
    "page": 1,
    "size": 10
}
```

#### 响应字段说明

| 字段 | 类型 | 说明 |
|------|------|------|
| `data` | Array | 会话列表 |
| `page` | int | 当前页码 |
| `size` | int | 每页大小 |

---

## 4. 获取会话详情

### `GET /api/agent/conversations/{id}`

获取会话完整视图，包含对话树结构和所有消息。

#### 路径参数

| 参数 | 类型 | 说明 |
|------|------|------|
| `id` | Integer | 会话 ID |

#### 响应示例

```json
{
    "conversation": {
        "id": 1,
        "currentLeafTurnId": 3,
        "title": "天气查询",
        "ownerId": null,
        "metadata": null,
        "createdAt": 1718700000000,
        "updatedAt": 1718700600000
    },
    "turns": [
        {
            "turn": {
                "id": 1,
                "conversationId": 1,
                "parentTurnId": null,
                "branchIndex": 0,
                "depth": 0,
                "summary": "用户询问北京天气",
                "createdAt": 1718700000000
            },
            "messages": [
                {
                    "id": 1,
                    "turnId": 1,
                    "role": "user",
                    "content": "北京今天天气怎么样？",
                    "reasoningContent": null,
                    "toolName": null,
                    "toolCallId": null,
                    "toolCallsJson": null,
                    "turnSequence": 0,
                    "promptTokens": null,
                    "completionTokens": null,
                    "modelName": null,
                    "createdAt": 1718700000000
                },
                {
                    "id": 2,
                    "turnId": 1,
                    "role": "assistant",
                    "content": "北京今天晴天，25°C",
                    "reasoningContent": null,
                    "toolName": null,
                    "toolCallId": null,
                    "toolCallsJson": "[{\"id\":\"call_abc\",\"name\":\"GetWeather\",\"arguments\":\"{\\\"city\\\":\\\"北京\\\"}\"}]",
                    "turnSequence": 1,
                    "promptTokens": 150,
                    "completionTokens": 30,
                    "modelName": "deepseek-chat",
                    "createdAt": 1718700001000
                },
                {
                    "id": 3,
                    "turnId": 1,
                    "role": "tool",
                    "content": "晴天，25°C",
                    "reasoningContent": null,
                    "toolName": "GetWeather",
                    "toolCallId": "call_abc",
                    "toolCallsJson": null,
                    "turnSequence": 2,
                    "promptTokens": null,
                    "completionTokens": null,
                    "modelName": null,
                    "createdAt": 1718700002000
                }
            ]
        }
    ],
    "snapshots": []
}
```

#### 错误响应

| HTTP 状态码 | 说明 | 响应 |
|:-----------:|------|------|
| 404 | 会话不存在 | `{"error": "会话不存在: id=999"}` |

---

## 5. 删除会话

### `DELETE /api/agent/conversations/{id}`

删除指定会话及其所有 turn 和消息。

#### 路径参数

| 参数 | 类型 | 说明 |
|------|------|------|
| `id` | Integer | 会话 ID |

#### 响应示例

```json
{
    "success": true,
    "id": 1
}
```

#### 错误响应

| HTTP 状态码 | 说明 | 响应 |
|:-----------:|------|------|
| 404 | 会话不存在 | `{"error": "会话不存在: id=999"}` |

---

## 6. 重命名会话

### `PATCH /api/agent/conversations/{id}/title`

修改会话标题。

#### 路径参数

| 参数 | 类型 | 说明 |
|------|------|------|
| `id` | Integer | 会话 ID |

#### 请求体

| 字段 | 类型 | 必填 | 说明 |
|------|------|:----:|------|
| `title` | String | ✅ | 新标题（不能为空） |

#### 请求示例

```json
{
    "title": "北京天气讨论"
}
```

#### 响应示例

```json
{
    "success": true,
    "id": 1,
    "title": "北京天气讨论"
}
```

#### 错误响应

| HTTP 状态码 | 说明 | 响应 |
|:-----------:|------|------|
| 400 | 标题为空 | `{"error": "title 不能为空"}` |
| 404 | 会话不存在 | `{"error": "会话不存在: id=999"}` |
