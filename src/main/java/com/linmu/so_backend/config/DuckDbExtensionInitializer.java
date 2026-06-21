package com.linmu.so_backend.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;

/**
 * DuckDB 扩展加载器
 *
 * <p>在应用启动时加载必要的 DuckDB 扩展：
 * <ul>
 *   <li><b>VSS</b>：向量相似度检索扩展，用于 RAG 知识库的向量检索</li>
 *   <li><b>DuckPGQ</b>：属性图查询扩展（SQL/PGQ），支持知识图谱的构建和图遍历查询</li>
 * </ul>
 *
 * <p>使用 {@code SET autoinstall_known_extensions=1} 和
 * {@code SET autoload_known_extensions=1} 持久化配置，
 * 之后所有连接（包括 HikariCP 池中的连接）都会自动加载已知扩展。
 *
 * <p>注意：DuckPGQ 是社区扩展，需通过 {@code FROM community} 指定安装源。
 *
 * <p>关键时序：
 * <ol>
 *   <li>DataSource Bean 创建后立即触发本 Bean（InitializingBean）</li>
 *   <li>开启自动安装/加载扩展</li>
 *   <li>安装并加载 VSS、DuckPGQ 扩展</li>
 *   <li>spring.sql.init 执行 schema 文件，向量/图类型可用</li>
 * </ol>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class DuckDbExtensionInitializer implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(DuckDbExtensionInitializer.class);

    @Autowired
    private DataSource dataSource;

    @Override
    public void afterPropertiesSet() throws Exception {
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {

            log.info("配置 DuckDB 自动加载已知扩展...");

            // 开启自动安装（首次需要从网络下载）
            stmt.execute("SET autoinstall_known_extensions=1");
            // 开启自动加载（连接时自动 LOAD）
            stmt.execute("SET autoload_known_extensions=1");

            // ===== VSS 向量检索扩展（内置扩展）=====
            log.info("正在安装 DuckDB VSS 扩展...");
            stmt.execute("INSTALL vss");
            log.info("正在加载 VSS 扩展...");
            stmt.execute("LOAD vss");
            log.info("DuckDB VSS 扩展加载成功");

            // ===== DuckPGQ 属性图查询扩展（社区扩展）=====
            log.info("正在安装 DuckPGQ 扩展（社区源）...");
            stmt.execute("INSTALL duckpgq FROM community");
            log.info("正在加载 DuckPGQ 扩展...");
            stmt.execute("LOAD duckpgq");
            log.info("DuckPGQ 扩展加载成功");

        } catch (Exception e) {
            log.error("DuckDB 扩展加载失败", e);
            throw new RuntimeException("DuckDB 扩展加载失败", e);
        }
    }
}
