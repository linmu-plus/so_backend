package com.linmu.so_backend.repository;

import com.linmu.so_backend.repository.model.Chunk;
import com.linmu.so_backend.repository.model.ChunkSearchResult;
import org.apache.ibatis.annotations.*;

import java.util.List;

/**
 * Chunk 数据访问层（MyBatis 注解方式）
 *
 * <p>使用 DuckDB VSS 扩展进行向量相似度搜索。
 *
 * <p>由于 MyBatis 没有内置 float[] TypeHandler，
 * 这里将 float[] 序列化为 PostgreSQL/DuckDB 标准数组字面量 "[1.0,2.0,...]"
 * 再通过 CAST(... AS FLOAT[1024]) 转换为数组类型。
 */
@Mapper
public interface ChunkMapper {

    /**
     * 插入文本块（包含向量）
     *
     * <p>注意：这里使用自定义方法 floatArrayToString 将 float[] 转为字符串字面量。
     * MyBatis 会将 floatArrayToString(#{embedding}) 调用的结果作为字符串参数。
     */
    @Insert("""
        INSERT INTO chunks (id, doc_id, chunk_index, content, embedding, previous_chunk_id, next_chunk_id)
        VALUES (nextval('chunks_seq'), #{docId}, #{chunkIndex}, #{content},
                CAST(#{embeddingStr} AS FLOAT[1024]), #{previousChunkId}, #{nextChunkId})
        """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Chunk chunk);

    /**
     * 根据 ID 查询文本块
     */
    @Select("""
        SELECT id, doc_id AS docId, chunk_index AS chunkIndex, content,
               embedding, previous_chunk_id AS previousChunkId,
               next_chunk_id AS nextChunkId, created_at AS createdAt
        FROM chunks
        WHERE id = #{id}
        """)
    Chunk selectById(@Param("id") Integer id);

    /**
     * 根据文档 ID 查询所有文本块
     */
    @Select("""
        SELECT id, doc_id AS docId, chunk_index AS chunkIndex, content,
               embedding, previous_chunk_id AS previousChunkId,
               next_chunk_id AS nextChunkId, created_at AS createdAt
        FROM chunks
        WHERE doc_id = #{docId}
        ORDER BY chunk_index ASC
        """)
    List<Chunk> selectByDocId(@Param("docId") Integer docId);

    /**
     * 更新文本块的前后块指针
     */
    @Update("""
        UPDATE chunks
        SET previous_chunk_id = #{previousChunkId},
            next_chunk_id = #{nextChunkId}
        WHERE id = #{id}
        """)
    int updatePointers(Chunk chunk);

    /**
     * 向量相似度搜索（带距离分数）
     *
     * <p>接收 String 类型的数组字面量，由 RagRepository 在调用前转换。
     */
    @Select("""
        SELECT
            id,
            doc_id AS docId,
            chunk_index AS chunkIndex,
            content,
            array_cosine_distance(embedding, CAST(#{embeddingStr} AS FLOAT[1024])) AS distance
        FROM chunks
        WHERE embedding IS NOT NULL
        ORDER BY distance ASC
        LIMIT #{limit}
        """)
    List<ChunkSearchResult> searchByVector(@Param("embeddingStr") String embeddingStr,
                                            @Param("limit") int limit);

    /**
     * 按文档过滤的向量相似度搜索
     */
    @Select("""
        SELECT
            id,
            doc_id AS docId,
            chunk_index AS chunkIndex,
            content,
            array_cosine_distance(embedding, CAST(#{embeddingStr} AS FLOAT[1024])) AS distance
        FROM chunks
        WHERE embedding IS NOT NULL
          AND doc_id = #{docId}
        ORDER BY distance ASC
        LIMIT #{limit}
        """)
    List<ChunkSearchResult> searchByVectorAndDocId(@Param("embeddingStr") String embeddingStr,
                                                     @Param("docId") Integer docId,
                                                     @Param("limit") int limit);

    /**
     * 创建 HNSW 向量索引
     */
    @Update("CREATE INDEX IF NOT EXISTS idx_chunks_hnsw ON chunks USING HNSW (embedding)")
    void createHnswIndex();

    /**
     * 删除文档的所有文本块
     */
    @Delete("DELETE FROM chunks WHERE doc_id = #{docId}")
    int deleteByDocId(@Param("docId") Integer docId);

    /**
     * 删除指定文本块
     */
    @Delete("DELETE FROM chunks WHERE id = #{id}")
    int deleteById(@Param("id") Integer id);
}
