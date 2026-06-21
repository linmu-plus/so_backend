-- ============================================================
-- 记忆系统表结构（第二序 second-order）
-- 用于存储 LLM 对话历史、分支消息、记忆快照
-- 数据库：DuckDB
-- 特性：无软删除、毫秒级时间戳、应用层维护叶子节点
-- ============================================================

-- ============================================================
-- 序列
-- ============================================================
CREATE SEQUENCE IF NOT EXISTS conversations_seq START 1;
CREATE SEQUENCE IF NOT EXISTS turns_seq START 1;
CREATE SEQUENCE IF NOT EXISTS messages_seq START 1;
CREATE SEQUENCE IF NOT EXISTS memory_snapshots_seq START 1;

-- ============================================================
-- 会话表（一个会话 = 一段完整对话）
-- ============================================================
CREATE TABLE IF NOT EXISTS conversations (
    id INTEGER PRIMARY KEY DEFAULT nextval('conversations_seq'),
    -- 当前激活的叶子节点（新消息会添加到这个节点之后）
    current_leaf_turn_id INTEGER,
    -- 会话标题（可由 LLM 自动生成或用户手动设置）
    title TEXT,
    -- 会话创建者 / 所属用户（预留多用户支持）
    owner_id TEXT,
    -- 元数据（JSON 字符串：模型、温度、token 数等）
    metadata TEXT,
    created_at BIGINT NOT NULL DEFAULT epoch_ms(now()),
    updated_at BIGINT NOT NULL DEFAULT epoch_ms(now())
);

-- ============================================================
-- 对话节点表（树形结构，支持消息分叉/重新生成）
-- 同一会话可分叉出多个分支，模拟 ChatGPT "重新生成回答"
--
-- 注意：原 SQLite 设计中有 parent_turn_id_key 生成列用于 UNIQUE 约束
--   DuckDB 不支持 STORED 生成列在 CREATE TABLE 内联定义
--   这里改用应用层维护 + 普通 UNIQUE 约束（依赖 NULL≠NULL 特性）
-- ============================================================
CREATE TABLE IF NOT EXISTS turns (
    id INTEGER PRIMARY KEY DEFAULT nextval('turns_seq'),
    -- 所属会话
    conversation_id INTEGER NOT NULL,
    -- 父节点（NULL 表示根节点 / 会话起始）
    parent_turn_id INTEGER,
    -- 兄弟节点序号（同一父节点下从 0 开始）
    branch_index INTEGER NOT NULL,
    -- 树深度（根节点 = 0）
    depth INTEGER NOT NULL,
    -- 轮次摘要（LLM 生成的简短描述，用于历史回溯）
    summary TEXT,
    created_at BIGINT NOT NULL DEFAULT epoch_ms(now())
    -- UNIQUE 约束：
    --   DuckDB 中 NULL ≠ NULL（标准 SQL），所以同一 conv 下根节点（parent_turn_id IS NULL）天然不互斥
    --   非 NULL 的父子关系：(conversation_id, parent_turn_id, branch_index) 唯一
    --   根节点由应用层确保唯一：每个会话最多一个 parent_turn_id IS NULL 的 turn
);

-- ============================================================
-- 消息表（一个 turn 可包含多条消息，如 user→assistant→tool→assistant）
-- ============================================================
CREATE TABLE IF NOT EXISTS messages (
    id INTEGER PRIMARY KEY DEFAULT nextval('messages_seq'),
    -- 所属 turn
    turn_id INTEGER NOT NULL,
    -- 角色枚举
    role TEXT NOT NULL CHECK(role IN ('user','assistant','tool','system')),
    -- 文本内容
    content TEXT,
    -- 思维链内容（o1 / DeepSeek-R1 等推理模型专用）
    reasoning_content TEXT,
    -- 工具调用相关
    tool_name TEXT,
    tool_call_id TEXT,
    -- 助手消息的工具调用列表（JSON 数组，仅 assistant 角色使用）
    -- 格式：[{"id":"call_xxx","name":"GetWeather","arguments":"{\"city\":\"北京\"}"},...]
    tool_calls_json TEXT,
    -- turn 内消息顺序（同一 turn 内 user→assistant 顺序固定）
    turn_sequence INTEGER NOT NULL,
    -- 消耗的 token 数（可选记录）
    prompt_tokens INTEGER,
    completion_tokens INTEGER,
    -- 使用的模型名称
    model_name TEXT,
    created_at BIGINT NOT NULL DEFAULT epoch_ms(now()),
    -- 同一 turn 内 turn_sequence 必须唯一
    UNIQUE(turn_id, turn_sequence),
    -- 角色与 tool_call_id 逻辑互斥：
    --   user / assistant / system 不应有 tool_call_id
    --   tool 必须有 tool_call_id
    CHECK((role IN ('user','assistant','system') AND tool_call_id IS NULL) OR
          (role = 'tool' AND tool_call_id IS NOT NULL))
);

-- ============================================================
-- 记忆快照表（重要对话节点的长期记忆压缩）
-- 当上下文超过 LLM 窗口时，将早期对话压缩为快照存储
-- ============================================================
CREATE TABLE IF NOT EXISTS memory_snapshots (
    id INTEGER PRIMARY KEY DEFAULT nextval('memory_snapshots_seq'),
    -- 所属会话
    conversation_id INTEGER NOT NULL,
    -- 快照对应的 turn（通常是压缩起点）
    up_to_turn_id INTEGER,
    -- 压缩后的摘要内容（LLM 生成）
    snapshot_content TEXT NOT NULL,
    -- 原始消息 token 总数
    original_token_count INTEGER,
    -- 压缩后 token 总数
    compressed_token_count INTEGER,
    -- 使用的压缩模型
    compression_model TEXT,
    created_at BIGINT NOT NULL DEFAULT epoch_ms(now())
);

-- ============================================================
-- 索引
-- ============================================================
-- 会话：按更新时间倒序（最近会话置顶）
CREATE INDEX IF NOT EXISTS idx_conversations_updated_at ON conversations(updated_at DESC);
-- 会话：按 owner 查询
CREATE INDEX IF NOT EXISTS idx_conversations_owner ON conversations(owner_id);

-- turn：按会话查询（最常用：加载整个会话树）
CREATE INDEX IF NOT EXISTS idx_turns_conversation_id ON turns(conversation_id);
-- turn：按父节点查询（加载某个节点的所有分支）
CREATE INDEX IF NOT EXISTS idx_turns_parent_turn_id ON turns(parent_turn_id);
-- turn：按会话+深度（按时间顺序回放）
CREATE INDEX IF NOT EXISTS idx_turns_conv_depth ON turns(conversation_id, depth);

-- message：按 turn 查询（加载某个 turn 的所有消息）
CREATE INDEX IF NOT EXISTS idx_messages_turn_id ON messages(turn_id);
-- message：按 tool_call_id 反查（tool 消息→对应 assistant 调用）
CREATE INDEX IF NOT EXISTS idx_messages_tool_call_id ON messages(tool_call_id);
-- message：按角色过滤
CREATE INDEX IF NOT EXISTS idx_messages_role ON messages(role);

-- snapshot：按会话查询所有快照
CREATE INDEX IF NOT EXISTS idx_snapshots_conversation_id ON memory_snapshots(conversation_id);

-- ============================================================
-- 迁移：为已存在的 messages 表添加 tool_calls_json 列
-- DuckDB 的 CREATE TABLE IF NOT EXISTS 不会添加新列到已有表，
-- 需要通过 ALTER TABLE 显式添加。IF NOT EXISTS 确保可重复执行。
-- ============================================================
ALTER TABLE messages ADD COLUMN IF NOT EXISTS tool_calls_json TEXT;

-- 迁移：为已存在的 messages 表添加 reasoning_content 列（思考模式专用）
-- 用于存储推理模型（如 DeepSeek-R1）的思维链内容
ALTER TABLE messages ADD COLUMN IF NOT EXISTS reasoning_content TEXT;
