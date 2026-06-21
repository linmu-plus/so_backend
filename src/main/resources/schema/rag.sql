-- DuckDB Schema
-- VSS 扩展由 DuckDbExtensionInitializer 在 spring.sql.init 之前加载
-- 此处再次 LOAD 以确保当前连接可用（SET autoload 可能不生效）

-- 确保 VSS 扩展已加载
LOAD vss;

-- ==================== 1. 文档表 ====================
CREATE TABLE IF NOT EXISTS documents (
    id INTEGER PRIMARY KEY,
    file_name TEXT NOT NULL,
    file_path TEXT NOT NULL UNIQUE,
    file_size BIGINT,
    created_at TIMESTAMP DEFAULT current_timestamp
);

-- 使用序列生成自增 ID
CREATE SEQUENCE IF NOT EXISTS documents_seq START 1;

-- ==================== 2. 文本块表（含向量） ====================
-- 设计：向量与文本合并存储，避免跨表 JOIN，提升 RAG 检索效率
-- 注意：DuckDB 不支持 FOREIGN KEY ... ON DELETE CASCADE，需在应用层处理级联删除
CREATE TABLE IF NOT EXISTS chunks (
    id INTEGER PRIMARY KEY,
    doc_id INTEGER NOT NULL REFERENCES documents(id),
    chunk_index INTEGER NOT NULL,
    content TEXT NOT NULL,
    embedding FLOAT[1024],                  -- VSS 扩展提供的向量类型
    previous_chunk_id INTEGER,              -- 自引用，指向前一块
    next_chunk_id INTEGER,                  -- 指向后一块
    created_at TIMESTAMP DEFAULT current_timestamp
);

CREATE SEQUENCE IF NOT EXISTS chunks_seq START 1;

-- 按文档查询加速
CREATE INDEX IF NOT EXISTS idx_chunks_doc_id ON chunks(doc_id);

-- HNSW 向量索引（数据量足够时启用，建议 1000+ 条）
-- CREATE INDEX IF NOT EXISTS idx_chunks_hnsw ON chunks USING HNSW (embedding);
