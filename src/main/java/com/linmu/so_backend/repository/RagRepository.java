package com.linmu.so_backend.repository;

import com.linmu.so_backend.repository.model.Chunk;
import com.linmu.so_backend.repository.model.ChunkSearchResult;
import com.linmu.so_backend.repository.model.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * RAG 持久层服务（DuckDB + JdbcTemplate 实现）
 *
 * <p><b>为什么不用 MyBatis？</b>
 * DuckDB JDBC 驱动不支持 java.sql.PreparedStatement 协议，
 * MyBatis 默认使用 PreparedStatement 会报
 * {@code SQLFeatureNotSupportedException: prepareStatement}。
 *
 * <p>本实现使用 Spring 的 {@link JdbcTemplate} + 原生 {@link java.sql.Statement}，
 * 手动拼接 SQL 字符串（数据来自内部，全部经过校验，安全可控）。
 *
 * <p>核心策略：
 * <ul>
 *   <li>将 Java 对象转为 SQL 字面量后，拼接成最终 SQL</li>
 *   <li>使用 {@code connection.createStatement().execute(sql)} 执行</li>
 *   <li>查询结果通过 RowMapper 映射</li>
 * </ul>
 */
@Repository
public class RagRepository {

    private static final Logger log = LoggerFactory.getLogger(RagRepository.class);

    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public RagRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    // ==================== 工具方法 ====================

    /**
     * 字符串转义（单引号 → 两个单引号）
     */
    private static String escape(String s) {
        if (s == null) return null;
        return s.replace("'", "''");
    }

    /**
     * 将 float[] 转为 DuckDB 数组字面量字符串
     */
    public static String toArrayLiteral(float[] embedding) {
        if (embedding == null || embedding.length == 0) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder(embedding.length * 8);
        sb.append('[');
        for (int i = 0; i < embedding.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(embedding[i]);
        }
        sb.append(']');
        return sb.toString();
    }

    /**
     * 解析 DuckDB FLOAT[] 字符串字面量为 float[]
     *
     * <p>输入格式如："[0.1, 0.2, 0.3]"
     */
    private static float[] parseArrayLiteral(String s) {
        if (s == null || s.length() < 2) {
            return new float[0];
        }
        String inner = s.substring(1, s.length() - 1).trim();
        if (inner.isEmpty()) return new float[0];
        String[] parts = inner.split(",");
        float[] result = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            result[i] = Float.parseFloat(parts[i].trim());
        }
        return result;
    }

    /**
     * 执行 INSERT/UPDATE/DELETE SQL
     */
    private int executeUpdate(String sql) {
        return jdbcTemplate.update(sql);
    }

    /**
     * 执行 INSERT 并返回自增 ID
     *
     * <p>通过 currval('seq_name') 获取刚插入的序列值
     */
    private int executeInsertWithSeq(String sql, String seqName) {
        // 先执行 INSERT
        jdbcTemplate.execute(sql);
        // 再查询当前序列值
        return jdbcTemplate.queryForObject(
                "SELECT currval('" + seqName + "')",
                Integer.class);
    }

    // ==================== Document 操作 ====================

    /**
     * 保存文档
     */
    public int saveDocument(Document document) {
        String sql = "INSERT INTO documents (id, file_name, file_path, file_size) VALUES ("
                + "nextval('documents_seq'), "
                + "'" + escape(document.getFileName()) + "', "
                + "'" + escape(document.getFilePath()) + "', "
                + (document.getFileSize() != null ? document.getFileSize() : "NULL")
                + ")";
        int id = executeInsertWithSeq(sql, "documents_seq");
        document.setId(id);
        return id;
    }

    /**
     * 根据 ID 获取文档
     */
    public Document getDocumentById(Integer id) {
        String sql = "SELECT id, file_name, file_path, file_size, created_at FROM documents WHERE id = " + id;
        List<Document> results = jdbcTemplate.query(sql, documentRowMapper());
        return results.isEmpty() ? null : results.get(0);
    }

    /**
     * 根据文件路径获取文档
     */
    public Document getDocumentByFilePath(String filePath) {
        String sql = "SELECT id, file_name, file_path, file_size, created_at FROM documents "
                + "WHERE file_path = '" + escape(filePath) + "'";
        List<Document> results = jdbcTemplate.query(sql, documentRowMapper());
        return results.isEmpty() ? null : results.get(0);
    }

    /**
     * 获取所有文档（无分页，谨慎使用）
     *
     * @deprecated 请使用 {@link #getAllDocumentsPaged(int, int, String)}
     */
    @Deprecated
    public List<Document> getAllDocuments() {
        String sql = "SELECT id, file_name, file_path, file_size, created_at FROM documents ORDER BY id";
        return jdbcTemplate.query(sql, documentRowMapper());
    }

    /**
     * 分页查询文档（支持按文件扩展名过滤）
     *
     * @param offset  偏移量
     * @param limit   每页大小
     * @param fileExt 文件扩展名过滤（null 不过滤）
     * @return 文档列表
     */
    public List<Document> getAllDocumentsPaged(int offset, int limit, String fileExt) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, file_name, file_path, file_size, created_at FROM documents");
        if (fileExt != null && !fileExt.trim().isEmpty()) {
            // 用 LOWER 确保大小写不敏感
            sql.append(" WHERE LOWER(file_name) LIKE LOWER('%.")
                    .append(escape(fileExt.trim().replace("'", "''"))).append("')");
        }
        sql.append(" ORDER BY id LIMIT ").append(limit)
                .append(" OFFSET ").append(offset);
        return jdbcTemplate.query(sql.toString(), documentRowMapper());
    }

    /**
     * 统计文档数量（支持按文件扩展名过滤）
     *
     * @param fileExt 文件扩展名过滤（null 不过滤）
     * @return 文档总数
     */
    public int countDocuments(String fileExt) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM documents");
        if (fileExt != null && !fileExt.trim().isEmpty()) {
            sql.append(" WHERE LOWER(file_name) LIKE LOWER('%.")
                    .append(escape(fileExt.trim().replace("'", "''"))).append("')");
        }
        Integer count = jdbcTemplate.queryForObject(sql.toString(), Integer.class);
        return count != null ? count : 0;
    }

    /**
     * 删除文档（级联删除关联的 chunks）
     *
     * <p>DuckDB 不支持 FOREIGN KEY ... ON DELETE CASCADE，
     * 因此在应用层先删除所有 chunks 再删除 documents。
     *
     * @param id 文档 ID
     * @return 被删除的 chunk 数量
     */
    public int deleteDocument(Integer id) {
        // 1. 先删除该文档下所有 chunks
        int chunkCount = jdbcTemplate.update("DELETE FROM chunks WHERE doc_id = " + id);
        log.debug("级联删除 chunks: docId={}, count={}", id, chunkCount);

        // 2. 再删除 documents
        jdbcTemplate.update("DELETE FROM documents WHERE id = " + id);
        return chunkCount;
    }

    /**
     * 根据文件路径删除文档（级联删除 chunks）
     *
     * @param filePath 文件路径
     * @return 是否成功删除（false 表示文件未入库）
     */
    public boolean deleteDocumentByFilePath(String filePath) {
        Document doc = getDocumentByFilePath(filePath);
        if (doc == null) {
            return false;
        }
        deleteDocument(doc.getId());
        return true;
    }

    // ==================== Chunk 操作 ====================

    /**
     * 保存文本块（包含向量）
     */
    public int saveChunk(Chunk chunk) {
        String embeddingLiteral = toArrayLiteral(chunk.getEmbedding());
        String sql = "INSERT INTO chunks (id, doc_id, chunk_index, content, embedding) VALUES ("
                + "nextval('chunks_seq'), "
                + chunk.getDocId() + ", "
                + chunk.getChunkIndex() + ", "
                + "'" + escape(chunk.getContent()) + "', "
                + "CAST('" + embeddingLiteral + "' AS FLOAT[1024])"
                + ")";
        int id = executeInsertWithSeq(sql, "chunks_seq");
        chunk.setId(id);
        return id;
    }

    /**
     * 批量保存文本块
     */
    public int saveChunks(List<Chunk> chunks) {
        int count = 0;
        for (Chunk chunk : chunks) {
            saveChunk(chunk);
            count++;
        }
        return count;
    }

    /**
     * 根据 ID 获取文本块
     */
    public Chunk getChunkById(Integer id) {
        String sql = "SELECT id, doc_id, chunk_index, content, embedding, previous_chunk_id, next_chunk_id, created_at "
                + "FROM chunks WHERE id = " + id;
        List<Chunk> results = jdbcTemplate.query(sql, chunkRowMapper());
        return results.isEmpty() ? null : results.get(0);
    }

    /**
     * 获取文档的所有文本块
     */
    public List<Chunk> getChunksByDocId(Integer docId) {
        String sql = "SELECT id, doc_id, chunk_index, content, embedding, previous_chunk_id, next_chunk_id, created_at "
                + "FROM chunks WHERE doc_id = " + docId + " ORDER BY chunk_index";
        return jdbcTemplate.query(sql, chunkRowMapper());
    }

    /**
     * 更新文本块的前后块指针
     */
    public int updateChunkPointers(Chunk chunk) {
        String sql = "UPDATE chunks SET "
                + "previous_chunk_id = " + (chunk.getPreviousChunkId() != null ? chunk.getPreviousChunkId() : "NULL") + ", "
                + "next_chunk_id = " + (chunk.getNextChunkId() != null ? chunk.getNextChunkId() : "NULL")
                + " WHERE id = " + chunk.getId();
        return executeUpdate(sql);
    }

    /**
     * 删除文本块
     */
    public void deleteChunk(Integer id) {
        jdbcTemplate.execute("DELETE FROM chunks WHERE id = " + id);
    }

    // ==================== 向量搜索 ====================

    /**
     * 向量相似度搜索（带距离分数）
     */
    public List<ChunkSearchResult> searchSimilarChunks(float[] queryVector, int limit) {
        String embeddingLiteral = toArrayLiteral(queryVector);
        String sql = "SELECT id, doc_id, chunk_index, content, embedding, "
                + "array_cosine_distance(embedding, CAST('" + embeddingLiteral + "' AS FLOAT[1024])) AS distance "
                + "FROM chunks "
                + "ORDER BY distance "
                + "LIMIT " + limit;
        return jdbcTemplate.query(sql, searchResultRowMapper());
    }

    /**
     * 按文档过滤的向量相似度搜索
     */
    public List<ChunkSearchResult> searchSimilarChunksInDoc(float[] queryVector, Integer docId, int limit) {
        String embeddingLiteral = toArrayLiteral(queryVector);
        String sql = "SELECT id, doc_id, chunk_index, content, embedding, "
                + "array_cosine_distance(embedding, CAST('" + embeddingLiteral + "' AS FLOAT[1024])) AS distance "
                + "FROM chunks "
                + "WHERE doc_id = " + docId + " "
                + "ORDER BY distance "
                + "LIMIT " + limit;
        return jdbcTemplate.query(sql, searchResultRowMapper());
    }

    /**
     * 创建 HNSW 向量索引
     */
    public void createVectorIndex() {
        jdbcTemplate.execute("CREATE INDEX IF NOT EXISTS idx_chunks_hnsw ON chunks USING HNSW (embedding)");
    }

    // ==================== Row Mappers ====================

    private RowMapper<Document> documentRowMapper() {
        return (rs, rowNum) -> {
            Document doc = new Document();
            doc.setId(rs.getInt("id"));
            doc.setFileName(rs.getString("file_name"));
            doc.setFilePath(rs.getString("file_path"));
            int fileSize = rs.getInt("file_size");
            doc.setFileSize(rs.wasNull() ? null : fileSize);
            doc.setCreatedAt(rs.getString("created_at"));
            return doc;
        };
    }

    private RowMapper<Chunk> chunkRowMapper() {
        return (rs, rowNum) -> {
            Chunk chunk = new Chunk();
            chunk.setId(rs.getInt("id"));
            chunk.setDocId(rs.getInt("doc_id"));
            chunk.setChunkIndex(rs.getInt("chunk_index"));
            chunk.setContent(rs.getString("content"));

            // 解析 DuckDB 数组字面量
            String embeddingStr = rs.getString("embedding");
            chunk.setEmbedding(parseArrayLiteral(embeddingStr));

            int prevId = rs.getInt("previous_chunk_id");
            chunk.setPreviousChunkId(rs.wasNull() ? null : prevId);
            int nextId = rs.getInt("next_chunk_id");
            chunk.setNextChunkId(rs.wasNull() ? null : nextId);
            chunk.setCreatedAt(rs.getString("created_at"));
            return chunk;
        };
    }

    private RowMapper<ChunkSearchResult> searchResultRowMapper() {
        return (rs, rowNum) -> {
            ChunkSearchResult result = new ChunkSearchResult();
            result.setId(rs.getInt("id"));
            result.setDocId(rs.getInt("doc_id"));
            result.setChunkIndex(rs.getInt("chunk_index"));
            result.setContent(rs.getString("content"));
            result.setDistance(rs.getDouble("distance"));
            return result;
        };
    }
}
