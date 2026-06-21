package com.linmu.so_backend.repository.model;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 图谱文档实体类，对应 graph_documents 表
 *
 * <p>与 RAG 的 {@link Document} 完全独立，仅存储图谱构建所需的文档元信息。
 * 不存储文档原文内容，原文由应用层在入库时解析后直接生成实体和关系。
 */
@Data
@Accessors(chain = true)
public class GraphDocument {

    /**
     * 文档唯一标识（自增主键）
     */
    private Integer id;

    /**
     * 文件名
     */
    private String fileName;

    /**
     * 文件路径（唯一约束，防止重复入库）
     */
    private String filePath;

    /**
     * 文件大小（字节）
     */
    private Long fileSize;

    /**
     * 创建时间
     */
    private String createdAt;
}