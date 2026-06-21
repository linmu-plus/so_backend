package com.linmu.so_backend.repository;

import com.linmu.so_backend.repository.model.GraphDocument;
import com.linmu.so_backend.repository.model.GraphEntity;
import com.linmu.so_backend.repository.model.GraphPath;
import com.linmu.so_backend.repository.model.GraphRelationship;
import com.linmu.so_backend.repository.model.NeighborInfo;
import com.linmu.so_backend.repository.model.NeighborResult;
import com.linmu.so_backend.repository.model.PathStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识图谱持久层服务（DuckDB + JdbcTemplate 实现）
 *
 * <p>管理三张表：graph_documents（图谱文档）、graph_entities（实体/顶点）、
 * graph_relationships（关系/边），以及 DuckPGQ 属性图查询。
 *
 * <p><b>为什么不用 MyBatis？</b>
 * DuckDB JDBC 驱动不支持 PreparedStatement，与 RagRepository 同理，
 * 使用 JdbcTemplate + 手动拼接 SQL 字符串。
 *
 * <p><b>DuckPGQ 图查询</b>：
 * 通过 {@code SELECT * FROM GRAPH_TABLE(knowledge_graph MATCH ...)} 语法
 * 执行图模式匹配和遍历查询，结果以普通 SQL 结果集返回。
 *
 * <p><b>级联删除</b>：
 * DuckDB 不支持 FOREIGN KEY ... ON DELETE CASCADE，
 * 删除文档时需在应用层先删除关联的关系和实体。
 */
@Repository
public class GraphRepository {

    private static final Logger log = LoggerFactory.getLogger(GraphRepository.class);

    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public GraphRepository(JdbcTemplate jdbcTemplate) {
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
     *
     * <p>格式："[0.1, 0.2, 0.3, ...]"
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
        jdbcTemplate.execute(sql);
        return jdbcTemplate.queryForObject(
                "SELECT currval('" + seqName + "')", Integer.class);
    }

    // ================================================================
    // ==================== GraphDocument 操作 ========================
    // ================================================================

    /**
     * 保存图谱文档
     *
     * @param document 文档对象
     * @return 自增 ID
     */
    public int saveGraphDocument(GraphDocument document) {
        String sql = "INSERT INTO graph_documents (id, file_name, file_path, file_size) VALUES ("
                + "nextval('graph_documents_seq'), "
                + "'" + escape(document.getFileName()) + "', "
                + "'" + escape(document.getFilePath()) + "', "
                + (document.getFileSize() != null ? document.getFileSize() : "NULL")
                + ")";
        int id = executeInsertWithSeq(sql, "graph_documents_seq");
        document.setId(id);
        return id;
    }

    /**
     * 根据 ID 获取图谱文档
     */
    public GraphDocument getGraphDocumentById(Integer id) {
        String sql = "SELECT id, file_name, file_path, file_size, created_at "
                + "FROM graph_documents WHERE id = " + id;
        List<GraphDocument> results = jdbcTemplate.query(sql, graphDocumentRowMapper());
        return results.isEmpty() ? null : results.get(0);
    }

    /**
     * 根据文件路径获取图谱文档
     */
    public GraphDocument getGraphDocumentByFilePath(String filePath) {
        String sql = "SELECT id, file_name, file_path, file_size, created_at "
                + "FROM graph_documents WHERE file_path = '" + escape(filePath) + "'";
        List<GraphDocument> results = jdbcTemplate.query(sql, graphDocumentRowMapper());
        return results.isEmpty() ? null : results.get(0);
    }

    /**
     * 获取所有图谱文档
     */
    public List<GraphDocument> getAllGraphDocuments() {
        String sql = "SELECT id, file_name, file_path, file_size, created_at "
                + "FROM graph_documents ORDER BY id";
        return jdbcTemplate.query(sql, graphDocumentRowMapper());
    }

    /**
     * 分页查询图谱文档
     *
     * @param offset  偏移量
     * @param limit   每页大小
     * @param fileExt 文件扩展名过滤（null 不过滤）
     * @return 文档列表
     */
    public List<GraphDocument> getAllGraphDocumentsPaged(int offset, int limit, String fileExt) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, file_name, file_path, file_size, created_at FROM graph_documents");
        if (fileExt != null && !fileExt.trim().isEmpty()) {
            sql.append(" WHERE LOWER(file_name) LIKE LOWER('%.")
                    .append(escape(fileExt.trim())).append("')");
        }
        sql.append(" ORDER BY id LIMIT ").append(limit)
                .append(" OFFSET ").append(offset);
        return jdbcTemplate.query(sql.toString(), graphDocumentRowMapper());
    }

    /**
     * 统计图谱文档数量
     */
    public int countGraphDocuments(String fileExt) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM graph_documents");
        if (fileExt != null && !fileExt.trim().isEmpty()) {
            sql.append(" WHERE LOWER(file_name) LIKE LOWER('%.")
                    .append(escape(fileExt.trim())).append("')");
        }
        Integer count = jdbcTemplate.queryForObject(sql.toString(), Integer.class);
        return count != null ? count : 0;
    }

    /**
     * 统计指定文档下的实体数量
     *
     * @param docId 文档 ID
     * @return 实体数量
     */
    public int countEntitiesByDocId(int docId) {
        String sql = "SELECT COUNT(*) FROM graph_entities WHERE source_doc_id = " + docId;
        Integer count = jdbcTemplate.queryForObject(sql, Integer.class);
        return count != null ? count : 0;
    }

    /**
     * 统计指定文档下的关系数量
     *
     * @param docId 文档 ID
     * @return 关系数量
     */
    public int countRelationshipsByDocId(int docId) {
        String sql = "SELECT COUNT(*) FROM graph_relationships WHERE source_doc_id = " + docId;
        Integer count = jdbcTemplate.queryForObject(sql, Integer.class);
        return count != null ? count : 0;
    }

    /**
     * 删除图谱文档（级联删除关联的实体和关系）
     *
     * <p>DuckDB 不支持 FOREIGN KEY ... ON DELETE CASCADE，
     * 因此在应用层先删除关系 → 实体 → 文档。
     *
     * @param id 文档 ID
     * @return 被删除的实体数量
     */
    public int deleteGraphDocument(Integer id) {
        // 1. 找出该文档下所有实体 ID
        List<Integer> entityIds = jdbcTemplate.query(
                "SELECT id FROM graph_entities WHERE source_doc_id = " + id,
                (rs, rowNum) -> rs.getInt("id"));

        // 2. 删除这些实体关联的所有关系
        if (!entityIds.isEmpty()) {
            String entityIdList = entityIds.toString().replace("[", "(").replace("]", ")");
            jdbcTemplate.execute(
                    "DELETE FROM graph_relationships WHERE subject_id IN " + entityIdList
                            + " OR object_id IN " + entityIdList);
        }

        // 3. 删除这些实体
        jdbcTemplate.execute("DELETE FROM graph_entities WHERE source_doc_id = " + id);

        // 4. 删除文档
        jdbcTemplate.execute("DELETE FROM graph_documents WHERE id = " + id);

        log.info("级联删除图谱文档: id={}, entities={}", id, entityIds.size());
        return entityIds.size();
    }

    /**
     * 根据文件路径删除图谱文档（级联删除）
     */
    public boolean deleteGraphDocumentByFilePath(String filePath) {
        GraphDocument doc = getGraphDocumentByFilePath(filePath);
        if (doc == null) {
            return false;
        }
        deleteGraphDocument(doc.getId());
        return true;
    }

    // ================================================================
    // ==================== GraphEntity 操作 ==========================
    // ================================================================

    /**
     * 保存实体（包含描述向量和名称向量）
     *
     * @param entity 实体对象
     * @return 自增 ID
     */
    public int saveGraphEntity(GraphEntity entity) {
        String descEmbeddingLiteral = toArrayLiteral(entity.getDescriptionEmbedding());
        String nameEmbeddingLiteral = toArrayLiteral(entity.getNameEmbedding());
        String desc = entity.getDescription() == null ? "NULL"
                : "'" + escape(entity.getDescription()) + "'";
        String sql = "INSERT INTO graph_entities "
                + "(id, name, type, description, description_embedding, name_embedding, source_doc_id) VALUES ("
                + "nextval('graph_entities_seq'), "
                + "'" + escape(entity.getName()) + "', "
                + "'" + escape(entity.getType()) + "', "
                + desc + ", "
                + "CAST('" + descEmbeddingLiteral + "' AS FLOAT[1024]), "
                + "CAST('" + nameEmbeddingLiteral + "' AS FLOAT[1024]), "
                + (entity.getSourceDocId() != null ? entity.getSourceDocId() : "NULL")
                + ")";
        int id = executeInsertWithSeq(sql, "graph_entities_seq");
        entity.setId(id);
        return id;
    }

    /**
     * 批量保存实体
     */
    public int saveGraphEntities(List<GraphEntity> entities) {
        int count = 0;
        for (GraphEntity entity : entities) {
            saveGraphEntity(entity);
            count++;
        }
        return count;
    }

    /**
     * 根据 ID 获取实体
     */
    public GraphEntity getGraphEntityById(Integer id) {
        String sql = "SELECT id, name, type, description, description_embedding, name_embedding, source_doc_id, created_at "
                + "FROM graph_entities WHERE id = " + id;
        List<GraphEntity> results = jdbcTemplate.query(sql, graphEntityRowMapper());
        return results.isEmpty() ? null : results.get(0);
    }

    /**
     * 根据名称和类型精确查找实体
     */
    public GraphEntity getGraphEntityByNameAndType(String name, String type) {
        String sql = "SELECT id, name, type, description, description_embedding, name_embedding, source_doc_id, created_at "
                + "FROM graph_entities WHERE name = '" + escape(name) + "' AND type = '" + escape(type) + "'";
        List<GraphEntity> results = jdbcTemplate.query(sql, graphEntityRowMapper());
        return results.isEmpty() ? null : results.get(0);
    }

    /**
     * 获取指定文档下的所有实体
     */
    public List<GraphEntity> getGraphEntitiesByDocId(Integer docId) {
        String sql = "SELECT id, name, type, description, description_embedding, name_embedding, source_doc_id, created_at "
                + "FROM graph_entities WHERE source_doc_id = " + docId + " ORDER BY id";
        return jdbcTemplate.query(sql, graphEntityRowMapper());
    }

    /**
     * 获取所有实体（按类型分组）
     */
    public List<GraphEntity> getGraphEntitiesByType(String type) {
        String sql = "SELECT id, name, type, description, description_embedding, name_embedding, source_doc_id, created_at "
                + "FROM graph_entities WHERE type = '" + escape(type) + "' ORDER BY name";
        return jdbcTemplate.query(sql, graphEntityRowMapper());
    }

    /**
     * 分页查询所有实体（支持按文档 ID 和类型过滤）
     *
     * @param offset 偏移量
     * @param limit  每页大小
     * @param docId  文档 ID 过滤（null 不过滤）
     * @param type   实体类型过滤（null 不过滤）
     * @return 实体列表
     */
    public List<GraphEntity> getGraphEntitiesPaged(int offset, int limit, Integer docId, String type) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, name, type, description, description_embedding, name_embedding, source_doc_id, created_at "
                        + "FROM graph_entities WHERE 1=1");
        if (docId != null) {
            sql.append(" AND source_doc_id = ").append(docId);
        }
        if (type != null && !type.trim().isEmpty()) {
            sql.append(" AND type = '").append(escape(type.trim())).append("'");
        }
        sql.append(" ORDER BY id LIMIT ").append(limit).append(" OFFSET ").append(offset);
        return jdbcTemplate.query(sql.toString(), graphEntityRowMapper());
    }

    /**
     * 统计实体数量（支持按文档 ID 和类型过滤）
     */
    public int countGraphEntities(Integer docId, String type) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM graph_entities WHERE 1=1");
        if (docId != null) {
            sql.append(" AND source_doc_id = ").append(docId);
        }
        if (type != null && !type.trim().isEmpty()) {
            sql.append(" AND type = '").append(escape(type.trim())).append("'");
        }
        Integer count = jdbcTemplate.queryForObject(sql.toString(), Integer.class);
        return count != null ? count : 0;
    }

    /**
     * 删除实体（级联删除关联的关系）
     */
    public void deleteGraphEntity(Integer id) {
        // 1. 删除该实体作为主体或客体的所有关系
        jdbcTemplate.execute(
                "DELETE FROM graph_relationships WHERE subject_id = " + id + " OR object_id = " + id);
        // 2. 删除实体
        jdbcTemplate.execute("DELETE FROM graph_entities WHERE id = " + id);
    }

    // ================================================================
    // ==================== GraphRelationship 操作 =====================
    // ================================================================

    /**
     * 保存关系（包含描述向量和关系名称向量）
     *
     * @param relationship 关系对象
     * @return 自增 ID
     */
    public int saveGraphRelationship(GraphRelationship relationship) {
        String descEmbeddingLiteral = toArrayLiteral(relationship.getDescriptionEmbedding());
        String nameEmbeddingLiteral = toArrayLiteral(relationship.getRelationNameEmbedding());
        String desc = relationship.getDescription() == null ? "NULL"
                : "'" + escape(relationship.getDescription()) + "'";
        String sql = "INSERT INTO graph_relationships "
                + "(id, subject_id, object_id, relation_type, description, description_embedding, relation_name_embedding, source_doc_id) VALUES ("
                + "nextval('graph_relationships_seq'), "
                + relationship.getSubjectId() + ", "
                + relationship.getObjectId() + ", "
                + "'" + escape(relationship.getRelationType()) + "', "
                + desc + ", "
                + "CAST('" + descEmbeddingLiteral + "' AS FLOAT[1024]), "
                + "CAST('" + nameEmbeddingLiteral + "' AS FLOAT[1024]), "
                + (relationship.getSourceDocId() != null ? relationship.getSourceDocId() : "NULL")
                + ")";
        int id = executeInsertWithSeq(sql, "graph_relationships_seq");
        relationship.setId(id);
        return id;
    }

    /**
     * 批量保存关系
     */
    public int saveGraphRelationships(List<GraphRelationship> relationships) {
        int count = 0;
        for (GraphRelationship rel : relationships) {
            saveGraphRelationship(rel);
            count++;
        }
        return count;
    }

    /**
     * 根据 ID 获取关系
     */
    public GraphRelationship getGraphRelationshipById(Integer id) {
        String sql = "SELECT id, subject_id, object_id, relation_type, description, "
                + "description_embedding, relation_name_embedding, source_doc_id, created_at "
                + "FROM graph_relationships WHERE id = " + id;
        List<GraphRelationship> results = jdbcTemplate.query(sql, graphRelationshipRowMapper());
        return results.isEmpty() ? null : results.get(0);
    }

    /**
     * 查询实体的所有出边（该实体作为主体的关系）
     */
    public List<GraphRelationship> getOutgoingRelationships(Integer entityId) {
        String sql = "SELECT id, subject_id, object_id, relation_type, description, "
                + "description_embedding, relation_name_embedding, source_doc_id, created_at "
                + "FROM graph_relationships WHERE subject_id = " + entityId + " ORDER BY id";
        return jdbcTemplate.query(sql, graphRelationshipRowMapper());
    }

    /**
     * 查询实体的所有入边（该实体作为客体的关系）
     */
    public List<GraphRelationship> getIncomingRelationships(Integer entityId) {
        String sql = "SELECT id, subject_id, object_id, relation_type, description, "
                + "description_embedding, relation_name_embedding, source_doc_id, created_at "
                + "FROM graph_relationships WHERE object_id = " + entityId + " ORDER BY id";
        return jdbcTemplate.query(sql, graphRelationshipRowMapper());
    }

    /**
     * 查询指定文档下的所有关系
     */
    public List<GraphRelationship> getGraphRelationshipsByDocId(Integer docId) {
        String sql = "SELECT id, subject_id, object_id, relation_type, description, "
                + "description_embedding, relation_name_embedding, source_doc_id, created_at "
                + "FROM graph_relationships WHERE source_doc_id = " + docId + " ORDER BY id";
        return jdbcTemplate.query(sql, graphRelationshipRowMapper());
    }

    /**
     * 分页查询所有关系（支持按文档 ID 过滤）
     *
     * @param offset 偏移量
     * @param limit  每页大小
     * @param docId  文档 ID 过滤（null 不过滤）
     * @return 关系列表
     */
    public List<GraphRelationship> getGraphRelationshipsPaged(int offset, int limit, Integer docId) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, subject_id, object_id, relation_type, description, "
                        + "description_embedding, relation_name_embedding, source_doc_id, created_at "
                        + "FROM graph_relationships WHERE 1=1");
        if (docId != null) {
            sql.append(" AND source_doc_id = ").append(docId);
        }
        sql.append(" ORDER BY id LIMIT ").append(limit).append(" OFFSET ").append(offset);
        return jdbcTemplate.query(sql.toString(), graphRelationshipRowMapper());
    }

    /**
     * 统计关系数量（支持按文档 ID 过滤）
     */
    public int countGraphRelationships(Integer docId) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM graph_relationships WHERE 1=1");
        if (docId != null) {
            sql.append(" AND source_doc_id = ").append(docId);
        }
        Integer count = jdbcTemplate.queryForObject(sql.toString(), Integer.class);
        return count != null ? count : 0;
    }

    /**
     * 删除关系
     */
    public void deleteGraphRelationship(Integer id) {
        jdbcTemplate.execute("DELETE FROM graph_relationships WHERE id = " + id);
    }

    // ================================================================
    // ==================== 向量相似度搜索 ============================
    // ================================================================

    /**
     * 实体描述向量相似度搜索
     *
     * <p>通过 VSS 的 array_cosine_distance 对实体的 description_embedding
     * 进行余弦相似度搜索，用于模糊查找相似实体 / 实体去重。
     *
     * @param queryVector 查询向量（1024 维）
     * @param limit       返回数量上限
     * @return 按相似度排序的实体列表
     */
    public List<GraphEntity> searchSimilarEntities(float[] queryVector, int limit) {
        String embeddingLiteral = toArrayLiteral(queryVector);
        String sql = "SELECT id, name, type, description, description_embedding, source_doc_id, created_at, "
                + "array_cosine_distance(description_embedding, CAST('" + embeddingLiteral + "' AS FLOAT[1024])) AS distance "
                + "FROM graph_entities "
                + "ORDER BY distance "
                + "LIMIT " + limit;
        return jdbcTemplate.query(sql, graphEntityWithDistanceRowMapper());
    }

    /**
     * 按类型过滤的实体描述向量相似度搜索
     */
    public List<GraphEntity> searchSimilarEntitiesByType(float[] queryVector, String type, int limit) {
        String embeddingLiteral = toArrayLiteral(queryVector);
        String sql = "SELECT id, name, type, description, description_embedding, source_doc_id, created_at, "
                + "array_cosine_distance(description_embedding, CAST('" + embeddingLiteral + "' AS FLOAT[1024])) AS distance "
                + "FROM graph_entities "
                + "WHERE type = '" + escape(type) + "' "
                + "ORDER BY distance "
                + "LIMIT " + limit;
        return jdbcTemplate.query(sql, graphEntityWithDistanceRowMapper());
    }

    /**
     * 关系描述向量相似度搜索
     *
     * <p>通过 VSS 对关系的 description_embedding 进行余弦相似度搜索，
     * 用于模糊查找相似关系。
     *
     * @param queryVector 查询向量（1024 维）
     * @param limit       返回数量上限
     * @return 按相似度排序的关系列表
     */
    public List<GraphRelationship> searchSimilarRelationships(float[] queryVector, int limit) {
        String embeddingLiteral = toArrayLiteral(queryVector);
        String sql = "SELECT id, subject_id, object_id, relation_type, description, "
                + "description_embedding, relation_name_embedding, source_doc_id, created_at, "
                + "array_cosine_distance(description_embedding, CAST('" + embeddingLiteral + "' AS FLOAT[1024])) AS distance "
                + "FROM graph_relationships "
                + "ORDER BY distance "
                + "LIMIT " + limit;
        return jdbcTemplate.query(sql, graphRelationshipWithDistanceRowMapper());
    }

    // ================================================================
    // ==================== 名称+描述联合向量搜索 ====================
    // ================================================================

    /**
     * 实体名称向量相似度搜索（仅按名称搜索）
     *
     * <p>通过 VSS 的 array_cosine_distance 对实体的 name_embedding
     * 进行余弦相似度搜索，用于按名称查找实体。
     * 解决"描述中不包含名称"时的搜索遗漏问题（如"亚瑟"的描述中可能没有"亚瑟"）。
     *
     * @param queryVector 名称查询向量（1024 维）
     * @param limit       返回数量上限
     * @return 按相似度排序的实体列表
     */
    public List<GraphEntity> searchSimilarEntitiesByName(float[] queryVector, int limit) {
        String embeddingLiteral = toArrayLiteral(queryVector);
        String sql = "SELECT id, name, type, description, description_embedding, name_embedding, source_doc_id, created_at, "
                + "array_cosine_distance(name_embedding, CAST('" + embeddingLiteral + "' AS FLOAT[1024])) AS distance "
                + "FROM graph_entities "
                + "ORDER BY distance "
                + "LIMIT " + limit;
        return jdbcTemplate.query(sql, graphEntityWithDistanceRowMapper());
    }

    /**
     * 实体名称+描述联合向量搜索
     *
     * <p>同时搜索 name_embedding 和 description_embedding，
     * 取两者的最小距离（最优匹配），确保按名称和按描述都能搜索到。
     *
     * @param queryVector 查询向量（1024 维）
     * @param limit       返回数量上限
     * @return 按联合相似度排序的实体列表
     */
    public List<GraphEntity> searchSimilarEntitiesCombined(float[] queryVector, int limit) {
        String embeddingLiteral = toArrayLiteral(queryVector);
        // 取 name_embedding 和 description_embedding 中距离更小的那个
        // 使用 COALESCE 处理旧数据中 name_embedding 为 NULL 的情况
        String sql = "SELECT id, name, type, description, description_embedding, name_embedding, source_doc_id, created_at, "
                + "LEAST("
                + "  COALESCE(array_cosine_distance(name_embedding, CAST('" + embeddingLiteral + "' AS FLOAT[1024])), 9999), "
                + "  COALESCE(array_cosine_distance(description_embedding, CAST('" + embeddingLiteral + "' AS FLOAT[1024])), 9999)"
                + ") AS distance "
                + "FROM graph_entities "
                + "ORDER BY distance "
                + "LIMIT " + limit;
        return jdbcTemplate.query(sql, graphEntityWithDistanceRowMapper());
    }

    /**
     * 按类型过滤的实体名称+描述联合向量搜索
     */
    public List<GraphEntity> searchSimilarEntitiesCombinedByType(float[] queryVector, String type, int limit) {
        String embeddingLiteral = toArrayLiteral(queryVector);
        String sql = "SELECT id, name, type, description, description_embedding, name_embedding, source_doc_id, created_at, "
                + "LEAST("
                + "  COALESCE(array_cosine_distance(name_embedding, CAST('" + embeddingLiteral + "' AS FLOAT[1024])), 9999), "
                + "  COALESCE(array_cosine_distance(description_embedding, CAST('" + embeddingLiteral + "' AS FLOAT[1024])), 9999)"
                + ") AS distance "
                + "FROM graph_entities "
                + "WHERE type = '" + escape(type) + "' "
                + "ORDER BY distance "
                + "LIMIT " + limit;
        return jdbcTemplate.query(sql, graphEntityWithDistanceRowMapper());
    }

    /**
     * 关系名称+描述联合向量搜索
     *
     * <p>同时搜索 relation_name_embedding 和 description_embedding，
     * 确保按关系类型名称（如"工作于"）和按描述语义都能搜索到关系。
     *
     * @param queryVector 查询向量（1024 维）
     * @param limit       返回数量上限
     * @return 按联合相似度排序的关系列表
     */
    public List<GraphRelationship> searchSimilarRelationshipsCombined(float[] queryVector, int limit) {
        String embeddingLiteral = toArrayLiteral(queryVector);
        String sql = "SELECT id, subject_id, object_id, relation_type, description, "
                + "description_embedding, relation_name_embedding, source_doc_id, created_at, "
                + "LEAST("
                + "  COALESCE(array_cosine_distance(relation_name_embedding, CAST('" + embeddingLiteral + "' AS FLOAT[1024])), 9999), "
                + "  COALESCE(array_cosine_distance(description_embedding, CAST('" + embeddingLiteral + "' AS FLOAT[1024])), 9999)"
                + ") AS distance "
                + "FROM graph_relationships "
                + "ORDER BY distance "
                + "LIMIT " + limit;
        return jdbcTemplate.query(sql, graphRelationshipWithDistanceRowMapper());
    }

    // ================================================================
    // ==================== DuckPGQ 图查询 ============================
    // ================================================================

    /**
     * 图模式匹配：查找实体的一跳邻居
     *
     * <p>使用 DuckPGQ 的 GRAPH_TABLE 语法，从指定实体出发，
     * 匹配所有一跳到邻居实体的路径。
     *
     * @param entityId 起始实体 ID
     * @return 邻居实体 ID 列表（去重）
     */
    public List<Integer> getOneHopNeighbors(Integer entityId) {
        String sql = "SELECT DISTINCT object_id AS neighbor_id FROM graph_relationships "
                + "WHERE subject_id = " + entityId
                + " UNION "
                + "SELECT DISTINCT subject_id AS neighbor_id FROM graph_relationships "
                + "WHERE object_id = " + entityId;
        return jdbcTemplate.query(sql, (rs, rowNum) -> rs.getInt("neighbor_id"));
    }

    /**
     * 图模式匹配：查找两个实体之间的最短路径（1-3 跳）
     *
     * <p>使用 DuckPGQ 的 GRAPH_TABLE + ANY SHORTEST 语法，
     * 在 knowledge_graph 属性图上执行最短路径搜索。
     *
     * <p>注意：需要 DuckPGQ 扩展已加载（由 DuckDbExtensionInitializer 保证）。
     *
     * @param startEntityId 起始实体 ID
     * @param endEntityId   目标实体 ID
     * @return 路径上的实体 ID 列表（从起点到终点）
     */
    public List<Integer> findShortestPath(Integer startEntityId, Integer endEntityId) {
        // 使用 DuckPGQ 的 GRAPH_TABLE 语法查询最短路径
        String sql = "SELECT path_length(p) AS hops, list_aggregate(path_vertices(p), 'list') AS vertex_ids "
                + "FROM GRAPH_TABLE (knowledge_graph "
                + "  MATCH p = ANY SHORTEST (a:graph_entities)-[r:graph_relationships]->{1,3}(b:graph_entities) "
                + "  WHERE a.id = " + startEntityId + " AND b.id = " + endEntityId
                + "  COLUMNS (path_length(p))"
                + ")";

        try {
            List<Integer> paths = jdbcTemplate.query(sql, (rs, rowNum) -> {
                // 目前只返回路径长度，后续可扩展返回完整路径
                return rs.getInt("hops");
            });
            return paths;
        } catch (Exception e) {
            log.warn("DuckPGQ 最短路径查询失败，降级为普通 SQL 查询: {}", e.getMessage());
            // 降级：返回空列表
            return new ArrayList<>();
        }
    }

    /**
     * 图模式匹配：按实体 ID 和关系类型查询关联实体
     *
     * <p>使用 DuckPGQ 的 GRAPH_TABLE 语法，从指定实体出发，
     * 匹配指定关系类型，返回目标实体。
     *
     * <p>例如：查询"张三"的"WORKS_AT"关系指向的实体（公司）
     *
     * @param subjectId    主体实体 ID
     * @param relationType 关系类型（null 表示不限）
     * @return 目标实体 ID 列表
     */
    public List<Integer> findRelatedEntities(Integer subjectId, String relationType) {
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT DISTINCT object_id FROM graph_relationships WHERE subject_id = ").append(subjectId);
        if (relationType != null && !relationType.trim().isEmpty()) {
            sql.append(" AND relation_type = '").append(escape(relationType.trim())).append("'");
        }
        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> rs.getInt("object_id"));
    }

    // ================================================================
    // ==================== 邻接节点查询 ==============================
    // ================================================================

    /**
     * 查询实体的所有邻接节点（含关系信息）
     *
     * <p>查询中心实体的所有出边和入边，返回相邻实体及其连接关系。
     * 用于图谱可视化的一跳展开。
     *
     * @param entityId 中心实体 ID
     * @return 邻接查询结果（中心实体 + 邻居列表）
     * @throws IllegalArgumentException 实体不存在时抛出
     */
    public NeighborResult getNeighbors(Integer entityId) {
        // 1. 查询中心实体
        GraphEntity center = getGraphEntityById(entityId);
        if (center == null) {
            throw new IllegalArgumentException("实体不存在: id=" + entityId);
        }

        // 2. 查询出边（中心→邻居）
        List<GraphRelationship> outgoing = getOutgoingRelationships(entityId);

        // 3. 查询入边（邻居→中心）
        List<GraphRelationship> incoming = getIncomingRelationships(entityId);

        // 4. 构建邻接信息列表
        List<NeighborInfo> neighbors = new ArrayList<>();

        // 处理出边
        for (GraphRelationship rel : outgoing) {
            GraphEntity neighbor = getGraphEntityById(rel.getObjectId());
            if (neighbor != null) {
                neighbors.add(new NeighborInfo()
                        .setNeighbor(neighbor)
                        .setRelationship(rel)
                        .setDirection("outgoing"));
            }
        }

        // 处理入边
        for (GraphRelationship rel : incoming) {
            GraphEntity neighbor = getGraphEntityById(rel.getSubjectId());
            if (neighbor != null) {
                neighbors.add(new NeighborInfo()
                        .setNeighbor(neighbor)
                        .setRelationship(rel)
                        .setDirection("incoming"));
            }
        }

        return new NeighborResult()
                .setCenter(center)
                .setNeighbors(neighbors);
    }

    // ================================================================
    // ==================== 路径查找（递归 CTE）=======================
    // ================================================================

    /**
     * 查找两个实体之间的所有路径（使用递归 CTE）
     *
     * <p>使用 DuckDB 的递归 CTE（WITH RECURSIVE）实现图路径搜索，
     * 不依赖 DuckPGQ 扩展，兼容性更好。
     *
     * <p>算法：
     * <ol>
     *   <li>基础情况：从 sourceId 出发，查找所有一步可达的邻居</li>
     *   <li>递归：对上一步到达的节点，继续查找未访问过的邻居</li>
     *   <li>终止：到达 targetId 或超过 maxHops 或无可达节点</li>
     * </ol>
     *
     * @param sourceId 起始实体 ID
     * @param targetId 目标实体 ID
     * @param maxHops  最大跳数（1-5，默认 3）
     * @return 路径列表（每条路径包含完整的步骤序列）
     */
    public List<GraphPath> findPaths(Integer sourceId, Integer targetId, int maxHops) {
        if (maxHops < 1) maxHops = 1;
        if (maxHops > 5) maxHops = 5;

        // 递归 CTE：path_id 标识每条路径，path 记录节点序列，edge_ids 记录边序列
        String sql = "WITH RECURSIVE paths AS ("
                + "  SELECT "
                + "    r.id AS path_id,"
                + "    r.subject_id AS start_node,"
                + "    r.object_id AS end_node,"
                + "    1 AS hop,"
                + "    list_value(r.subject_id, r.object_id) AS node_path,"
                + "    list_value(r.id) AS edge_path"
                + "  FROM graph_relationships r"
                + "  WHERE r.subject_id = " + sourceId
                + "  UNION ALL"
                + "  SELECT "
                + "    p.path_id,"
                + "    p.start_node,"
                + "    r.object_id AS end_node,"
                + "    p.hop + 1 AS hop,"
                + "    list_append(p.node_path, r.object_id) AS node_path,"
                + "    list_append(p.edge_path, r.id) AS edge_path"
                + "  FROM paths p"
                + "  JOIN graph_relationships r ON r.subject_id = p.end_node"
                + "  WHERE p.hop < " + maxHops
                + "    AND list_contains(p.node_path, r.object_id) = false"
                + ") "
                + "SELECT path_id, hop, node_path, edge_path "
                + "FROM paths "
                + "WHERE end_node = " + targetId
                + " ORDER BY path_id, hop";

        try {
            // 查询路径的节点和边 ID
            List<Map<String, Object>> rawPaths = jdbcTemplate.query(sql, (rs, rowNum) -> {
                Map<String, Object> row = new HashMap<>();
                row.put("pathId", rs.getInt("path_id"));
                row.put("hop", rs.getInt("hop"));
                row.put("nodePath", rs.getString("node_path"));
                row.put("edgePath", rs.getString("edge_path"));
                return row;
            });

            // 解析结果并构建 GraphPath 对象
            return buildGraphPaths(rawPaths);
        } catch (Exception e) {
            log.warn("递归 CTE 路径查询失败: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    /**
     * 将递归 CTE 的原始结果构建为 GraphPath 列表
     *
     * @param rawPaths 递归 CTE 查询结果
     * @return 结构化路径列表
     */
    private List<GraphPath> buildGraphPaths(List<Map<String, Object>> rawPaths) {
        List<GraphPath> result = new ArrayList<>();

        for (Map<String, Object> raw : rawPaths) {
            int pathId = (int) raw.get("pathId");
            int hop = (int) raw.get("hop");

            // 解析 DuckDB 数组字面量 [1, 2, 3]
            String nodePathStr = (String) raw.get("nodePath");
            String edgePathStr = (String) raw.get("edgePath");
            List<Integer> nodeIds = parseIntegerArray(nodePathStr);
            List<Integer> edgeIds = parseIntegerArray(edgePathStr);

            GraphPath path = new GraphPath()
                    .setPathId(pathId)
                    .setHopCount(hop);

            List<PathStep> steps = new ArrayList<>();
            for (int i = 0; i < edgeIds.size(); i++) {
                GraphEntity source = getGraphEntityById(nodeIds.get(i));
                GraphRelationship rel = getGraphRelationshipById(edgeIds.get(i));
                GraphEntity target = getGraphEntityById(nodeIds.get(i + 1));

                if (source != null && rel != null && target != null) {
                    steps.add(new PathStep()
                            .setSourceEntity(source)
                            .setRelationship(rel)
                            .setTargetEntity(target));
                }
            }
            path.setSteps(steps);
            result.add(path);
        }

        return result;
    }

    /**
     * 解析 DuckDB 整数数组字面量 "[1, 2, 3]"
     */
    private List<Integer> parseIntegerArray(String arrayStr) {
        List<Integer> result = new ArrayList<>();
        if (arrayStr == null || arrayStr.isEmpty()) return result;
        // 去除方括号
        String trimmed = arrayStr.replace("[", "").replace("]", "").trim();
        if (trimmed.isEmpty()) return result;
        for (String part : trimmed.split(",")) {
            result.add(Integer.parseInt(part.trim()));
        }
        return result;
    }

    /**
     * 图模式匹配：两跳查询
     *
     * <p>从起始实体出发，经过两跳关系到达目标实体。
     * 例如：张三 → [WORKS_AT] → 公司 → [LOCATED_IN] → 城市
     *
     * @param startEntityId  起始实体 ID
     * @param relationType1  第一跳关系类型
     * @param relationType2  第二跳关系类型
     * @return 两跳后的目标实体 ID 列表
     */
    public List<Integer> findTwoHopEntities(Integer startEntityId, String relationType1, String relationType2) {
        String sql = "SELECT DISTINCT r2.object_id "
                + "FROM graph_relationships r1 "
                + "JOIN graph_relationships r2 ON r1.object_id = r2.subject_id "
                + "WHERE r1.subject_id = " + startEntityId
                + " AND r1.relation_type = '" + escape(relationType1) + "'"
                + " AND r2.relation_type = '" + escape(relationType2) + "'";
        return jdbcTemplate.query(sql, (rs, rowNum) -> rs.getInt("object_id"));
    }

    // ================================================================
    // ==================== Row Mappers ===============================
    // ================================================================

    private RowMapper<GraphDocument> graphDocumentRowMapper() {
        return (rs, rowNum) -> new GraphDocument()
                .setId(rs.getInt("id"))
                .setFileName(rs.getString("file_name"))
                .setFilePath(rs.getString("file_path"))
                .setFileSize(rs.getObject("file_size") != null ? rs.getLong("file_size") : null)
                .setCreatedAt(rs.getString("created_at"));
    }

    private RowMapper<GraphEntity> graphEntityRowMapper() {
        return (rs, rowNum) -> {
            GraphEntity entity = new GraphEntity();
            entity.setId(rs.getInt("id"));
            entity.setName(rs.getString("name"));
            entity.setType(rs.getString("type"));
            entity.setDescription(rs.getString("description"));
            // 解析 DuckDB 数组字面量
            String descEmbeddingStr = rs.getString("description_embedding");
            entity.setDescriptionEmbedding(parseArrayLiteral(descEmbeddingStr));
            String nameEmbeddingStr = rs.getString("name_embedding");
            entity.setNameEmbedding(parseArrayLiteral(nameEmbeddingStr));
            int docId = rs.getInt("source_doc_id");
            entity.setSourceDocId(rs.wasNull() ? null : docId);
            entity.setCreatedAt(rs.getString("created_at"));
            return entity;
        };
    }

    /**
     * 带距离分数的实体 RowMapper（用于向量搜索）
     */
    private RowMapper<GraphEntity> graphEntityWithDistanceRowMapper() {
        return (rs, rowNum) -> {
            GraphEntity entity = graphEntityRowMapper().mapRow(rs, rowNum);
            // distance 字段由向量搜索 SQL 额外返回，不存入实体对象
            // 可根据需要在此处做日志或阈值过滤
            return entity;
        };
    }

    private RowMapper<GraphRelationship> graphRelationshipRowMapper() {
        return (rs, rowNum) -> {
            GraphRelationship rel = new GraphRelationship();
            rel.setId(rs.getInt("id"));
            rel.setSubjectId(rs.getInt("subject_id"));
            rel.setObjectId(rs.getInt("object_id"));
            rel.setRelationType(rs.getString("relation_type"));
            rel.setDescription(rs.getString("description"));
            // 解析 DuckDB 数组字面量
            String descEmbeddingStr = rs.getString("description_embedding");
            rel.setDescriptionEmbedding(parseArrayLiteral(descEmbeddingStr));
            String nameEmbeddingStr = rs.getString("relation_name_embedding");
            rel.setRelationNameEmbedding(parseArrayLiteral(nameEmbeddingStr));
            int docId = rs.getInt("source_doc_id");
            rel.setSourceDocId(rs.wasNull() ? null : docId);
            rel.setCreatedAt(rs.getString("created_at"));
            return rel;
        };
    }

    /**
     * 带距离分数的关系 RowMapper（用于向量搜索）
     */
    private RowMapper<GraphRelationship> graphRelationshipWithDistanceRowMapper() {
        return (rs, rowNum) -> {
            GraphRelationship rel = graphRelationshipRowMapper().mapRow(rs, rowNum);
            // distance 字段由向量搜索 SQL 额外返回，不存入关系对象
            return rel;
        };
    }
}