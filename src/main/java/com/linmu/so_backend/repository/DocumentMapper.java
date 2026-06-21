package com.linmu.so_backend.repository;

import com.linmu.so_backend.repository.model.Document;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * Document 数据访问层
 */
@Mapper
public interface DocumentMapper {

    /**
     * 插入文档
     *
     * @param document 文档实体
     * @return 影响行数
     */
    int insert(Document document);

    /**
     * 根据 ID 查询文档
     *
     * @param id 文档 ID
     * @return 文档实体
     */
    Document selectById(@Param("id") Integer id);

    /**
     * 根据文件路径查询文档
     *
     * @param filePath 文件路径
     * @return 文档实体
     */
    Document selectByFilePath(@Param("filePath") String filePath);

    /**
     * 查询所有文档
     *
     * @return 文档列表
     */
    List<Document> selectAll();

    /**
     * 删除文档
     *
     * @param id 文档 ID
     * @return 影响行数
     */
    int deleteById(@Param("id") Integer id);
}
