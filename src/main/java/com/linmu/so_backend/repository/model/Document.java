package com.linmu.so_backend.repository.model;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 文档实体类，对应 documents 表
 */
@Data
@Accessors(chain = true)
public class Document {
    /**
     * 文档唯一标识（自增主键）
     */
    private Integer id;

    /**
     * 文件名
     */
    private String fileName;

    /**
     * 文件路径
     */
    private String filePath;

    /**
     * 文件大小（字节）
     */
    private Integer fileSize;

    /**
     * 创建时间
     */
    private String createdAt;
}
