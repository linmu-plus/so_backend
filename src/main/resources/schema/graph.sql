-- ============================================================
-- DuckDB 知识图谱 Schema
-- ============================================================
-- 扩展要求：VSS（向量检索）+ DuckPGQ（属性图查询）
-- 扩展由 DuckDbExtensionInitializer 在 spring.sql.init 之前加载
-- ============================================================

-- 确保扩展已加载（DuckDbExtensionInitializer 已预加载，此处保险）
LOAD vss;
LOAD duckpgq;

-- ============================================================
-- 1. 图谱文档表（graph_documents）
-- ============================================================
-- 与 RAG 的 documents 表完全独立，互不依赖
-- 仅存储文档元信息，不存储文档原文内容
CREATE TABLE IF NOT EXISTS graph_documents (
    id INTEGER PRIMARY KEY,
    file_name VARCHAR NOT NULL,                     -- 文件名
    file_path VARCHAR NOT NULL UNIQUE,              -- 文件路径（唯一约束，防止重复入库）
    file_size BIGINT,                               -- 文件大小（字节）
    created_at TIMESTAMP DEFAULT current_timestamp  -- 创建时间
);

CREATE SEQUENCE IF NOT EXISTS graph_documents_seq START 1;

-- ============================================================
-- 2. 实体表（顶点）
-- ============================================================
-- 每个实体代表知识图谱中的一个节点
-- description_embedding 用于模糊搜索相似实体（向量检索）
-- name_embedding 用于按名称搜索实体（解决描述中不包含名称时的搜索遗漏问题）
CREATE TABLE IF NOT EXISTS graph_entities (
    id INTEGER PRIMARY KEY,
    name VARCHAR NOT NULL,                              -- 实体名称
    type VARCHAR NOT NULL,                              -- 实体类型：PERSON, ORGANIZATION, LOCATION, CONCEPT, EVENT 等
    description TEXT,                                   -- 实体描述（由 LLM 抽取生成）
    description_embedding FLOAT[1024],                  -- 描述文本的向量，用于模糊搜索 / 实体去重
    name_embedding FLOAT[1024],                         -- 实体名称的向量，用于按名称搜索（解决"亚瑟"的描述中不包含"亚瑟"的问题）
    source_doc_id INTEGER REFERENCES graph_documents(id),  -- 来源文档
    created_at TIMESTAMP DEFAULT current_timestamp
);

CREATE SEQUENCE IF NOT EXISTS graph_entities_seq START 1;

-- 按类型查询加速
CREATE INDEX IF NOT EXISTS idx_graph_entities_type ON graph_entities(type);
-- 按名称精确匹配
CREATE INDEX IF NOT EXISTS idx_graph_entities_name ON graph_entities(name);

-- ============================================================
-- 3. 关系表（边）
-- ============================================================
-- 描述两个实体之间的关系
-- description_embedding 用于模糊搜索相似关系（按描述语义搜索）
-- relation_name_embedding 用于按关系类型名称搜索（解决描述中不包含关系类型名时的搜索遗漏问题）
CREATE TABLE IF NOT EXISTS graph_relationships (
    id INTEGER PRIMARY KEY,
    subject_id INTEGER NOT NULL REFERENCES graph_entities(id),   -- 主体实体（源节点）
    object_id INTEGER NOT NULL REFERENCES graph_entities(id),    -- 客体实体（目标节点）
    relation_type VARCHAR NOT NULL,                              -- 关系类型：WORKS_AT, LOCATED_IN, PART_OF, RELATED_TO 等
    description TEXT,                                            -- 关系描述（由 LLM 抽取生成）
    description_embedding FLOAT[1024],                           -- 描述文本的向量，用于模糊搜索相似关系
    relation_name_embedding FLOAT[1024],                         -- 关系类型名称的向量，用于按名称搜索关系（如搜索"工作于"可匹配 WORKS_AT）
    source_doc_id INTEGER REFERENCES graph_documents(id),        -- 来源文档
    created_at TIMESTAMP DEFAULT current_timestamp
);

CREATE SEQUENCE IF NOT EXISTS graph_relationships_seq START 1;

-- 按主体查询出边
CREATE INDEX IF NOT EXISTS idx_graph_relationships_subject ON graph_relationships(subject_id);
-- 按客体查询入边
CREATE INDEX IF NOT EXISTS idx_graph_relationships_object ON graph_relationships(object_id);
-- 按关系类型查询
CREATE INDEX IF NOT EXISTS idx_graph_relationships_type ON graph_relationships(relation_type);

-- ============================================================
-- 4. DuckPGQ 属性图定义（暂缓）
-- ============================================================
-- 注意：当前 DuckPGQ 社区扩展对 CREATE PROPERTY GRAPH 语法支持不完整，
-- 启动时会报错。暂时注释，待扩展稳定后再启用。
-- 图查询可先通过 SQL JOIN 实现，无需依赖 PGQ。
-- ============================================================
-- CREATE PROPERTY GRAPH knowledge_graph
--   VERTEX TABLES (graph_entities)
--   EDGE TABLES (
--     graph_relationships
--       SOURCE KEY (subject_id) REFERENCES graph_entities (id)
--       DESTINATION KEY (object_id) REFERENCES graph_entities (id)
--   );

-- ============================================================
-- 5. 数据库迁移：兼容已有表结构
-- ============================================================
-- 如果表已存在但缺少 name_embedding 列（旧版 schema），
-- 通过 ALTER TABLE ADD COLUMN IF NOT EXISTS 追加缺失列。
-- 此语句对新表无影响（CREATE TABLE 已包含上述列），对旧表可安全补列。
ALTER TABLE graph_entities ADD COLUMN IF NOT EXISTS name_embedding FLOAT[1024];
ALTER TABLE graph_relationships ADD COLUMN IF NOT EXISTS relation_name_embedding FLOAT[1024];