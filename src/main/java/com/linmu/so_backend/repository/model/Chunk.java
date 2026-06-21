package com.linmu.so_backend.repository.model;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 文本块实体类（合并向量字段）
 *
 * <p>对应 chunks 表，包含文本内容和向量嵌入。
 *
 * <p>由于 MyBatis 没有内置 float[] TypeHandler，
 * embedding 字段用于接收查询结果，插入时需通过 embeddingStr 传递字符串形式。
 */
@Data
@Accessors(chain = true)
public class Chunk {
    /**
     * 文本块唯一标识（自增主键）
     */
    private Integer id;

    /**
     * 所属文档 ID
     */
    private Integer docId;

    /**
     * 块在文档中的顺序索引
     */
    private Integer chunkIndex;

    /**
     * 文本内容
     */
    private String content;

    /**
     * 向量嵌入（1024 维 Float 数组）
     *
     * <p>查询时由 MyBatis 自动填充；
     * 插入时通过 embeddingStr 字段传递。
     */
    private float[] embedding;

    /**
     * 向量字符串表示（用于 MyBatis 插入）
     *
     * <p>格式："[0.1, 0.2, ...]"，由 RagRepository.toArrayLiteral() 生成。
     * 仅在插入时使用，不会持久化到数据库。
     */
    private String embeddingStr;

    /**
     * 前一块 ID（用于构建双向链表）
     */
    private Integer previousChunkId;

    /**
     * 后一块 ID（用于构建双向链表）
     */
    private Integer nextChunkId;

    /**
     * 创建时间
     */
    private String createdAt;
}
