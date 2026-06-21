package com.linmu.so_backend.controller.dto;

import com.linmu.so_backend.repository.model.ChunkSearchResult;
import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 检索结果 DTO（Controller 层返回结构）
 *
 * <p>在 {@link ChunkSearchResult} 基础上附加以下业务字段：
 * <ul>
 *   <li>{@code similarity} - 余弦相似度（= 1 - distance）</li>
 *   <li>{@code fileName} - 所属文档的文件名（避免客户端二次查询）</li>
 *   <li>{@code contentPreview} - 内容预览（过长时截断）</li>
 * </ul>
 */
@Data
@Accessors(chain = true)
public class SearchHit {

    /**
     * 文本块 ID
     */
    private Integer chunkId;

    /**
     * 所属文档 ID
     */
    private Integer docId;

    /**
     * 所属文档的文件名
     */
    private String fileName;

    /**
     * 块在文档中的顺序
     */
    private Integer chunkIndex;

    /**
     * 文本内容（完整）
     */
    private String content;

    /**
     * 内容预览（最多 200 字符）
     */
    private String contentPreview;

    /**
     * 余弦距离（越小越相似）
     */
    private Double distance;

    /**
     * 余弦相似度（越大越相似，范围 [-1, 1]）
     */
    private Double similarity;
}
