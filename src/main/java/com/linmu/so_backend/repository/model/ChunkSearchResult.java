package com.linmu.so_backend.repository.model;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 向量搜索结果
 */
@Data
@Accessors(chain = true)
public class ChunkSearchResult {
    /**
     * 文本块 ID
     */
    private Integer id;

    /**
     * 所属文档 ID
     */
    private Integer docId;

    /**
     * 块在文档中的顺序
     */
    private Integer chunkIndex;

    /**
     * 文本内容
     */
    private String content;

    /**
     * 余弦距离（越小越相似）
     */
    private Double distance;
}
