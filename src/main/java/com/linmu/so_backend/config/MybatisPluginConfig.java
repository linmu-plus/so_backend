package com.linmu.so_backend.config;

import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;

import jakarta.annotation.PostConstruct;

/**
 * MyBatis 插件配置
 *
 * <p>将 {@link DuckDbPreparedStatementInterceptor} 注册到 MyBatis 的拦截器链中。
 *
 * <p>注意：拦截器需要通过 SqlSessionFactory 的 Configuration 注册，
 * Spring Boot 不提供直接的 Bean 配置方式，因此使用 @PostConstruct 在容器初始化后注册。
 */
@Configuration
public class MybatisPluginConfig {

    @Autowired
    private SqlSessionFactory sqlSessionFactory;

    @PostConstruct
    public void registerInterceptors() {
        org.apache.ibatis.session.Configuration configuration = sqlSessionFactory.getConfiguration();

        // MyBatis 3.5 提供的 addInterceptor 方法（单次注册一个）
        configuration.addInterceptor(new DuckDbPreparedStatementInterceptor());
    }
}
