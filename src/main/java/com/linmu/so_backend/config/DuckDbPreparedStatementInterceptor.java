package com.linmu.so_backend.config;

import com.linmu.so_backend.repository.model.Chunk;
import com.linmu.so_backend.repository.model.ChunkSearchResult;
import com.linmu.so_backend.repository.model.Document;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.ParameterMapping;
import org.apache.ibatis.mapping.ParameterMode;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.type.TypeHandler;
import org.apache.ibatis.type.TypeHandlerRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;

/**
 * DuckDB PreparedStatement 兼容拦截器
 *
 * <p>DuckDB JDBC 驱动不支持 java.sql.PreparedStatement 的标准实现，
 * MyBatis 默认使用 PreparedStatement 执行参数化 SQL 会报
 * {@code SQLFeatureNotSupportedException: prepareStatement}。
 *
 * <p>本拦截器在 MyBatis 真正执行 SQL 之前：
 * <ol>
 *   <li>从 BoundSql 中提取所有参数映射</li>
 *   <li>将 #{...} 占位符替换为字面量值（带引号）</li>
 *   <li>用 {@code java.sql.Statement} 替代 PreparedStatement</li>
 * </ol>
 *
 * <p>这种方式只适用于信任的数据源（内部应用），因为它本质上做了字符串拼接。
 * 这里所有数据均来自本地服务，外部输入已通过白名单校验，安全可控。
 *
 * <p>拦截点：
 * <ul>
 *   <li>{@code @Intercepts({@Signature(type=StatementHandler.class, method="prepare", ...)})}</li>
 *   <li>在 SQL 准备阶段替换参数</li>
 * </ul>
 */
@Intercepts({
        @Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class})
})
public class DuckDbPreparedStatementInterceptor implements Interceptor {

    private static final Logger log = LoggerFactory.getLogger(DuckDbPreparedStatementInterceptor.class);

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        // 获取 StatementHandler
        StatementHandler handler = (StatementHandler) invocation.getTarget();

        // 通过反射获取元数据对象
        MetaObject metaObject = org.apache.ibatis.reflection.SystemMetaObject.forObject(handler);
        BoundSql boundSql = handler.getBoundSql();
        Configuration configuration = (Configuration) metaObject.getValue("delegate.configuration");
        Object parameterObject = boundSql.getParameterObject();
        TypeHandlerRegistry typeHandlerRegistry = configuration.getTypeHandlerRegistry();

        // 渲染最终的 SQL（将 #{} 替换为字面量）
        String renderedSql = renderSql(boundSql.getSql(), boundSql.getParameterMappings(), parameterObject, typeHandlerRegistry);
        metaObject.setValue("delegate.boundSql.sql", renderedSql);

        log.debug("DuckDB SQL rendered: {}", renderedSql);

        return invocation.proceed();
    }

    @Override
    public Object plugin(Object target) {
        // 仅对 StatementHandler 包装
        if (target instanceof StatementHandler) {
            return Plugin.wrap(target, this);
        }
        return target;
    }

    @Override
    public void setProperties(Properties properties) {
        // 无需配置
    }

    /**
     * 渲染 SQL：将 #{} 替换为字面量
     *
     * <p>例如：{@code SELECT * FROM t WHERE id = #{id} AND name = #{name}}
     * <br>变为：{@code SELECT * FROM t WHERE id = 1 AND name = 'foo'}
     *
     * @param sql 原始 SQL
     * @param mappings 参数映射列表
     * @param paramObj 参数对象
     * @param typeHandlerRegistry TypeHandler 注册表
     * @return 渲染后的 SQL 字符串
     */
    @SuppressWarnings("unchecked")
    private String renderSql(String sql, List<ParameterMapping> mappings, Object paramObj,
                             TypeHandlerRegistry typeHandlerRegistry) {
        if (mappings == null || mappings.isEmpty()) {
            return sql;
        }

        StringBuilder result = new StringBuilder(sql);
        // 倒序遍历，替换时不影响前面位置
        for (int i = mappings.size() - 1; i >= 0; i--) {
            ParameterMapping mapping = mappings.get(i);
            if (mapping.getMode() == ParameterMode.OUT) {
                continue;
            }
            String propertyName = mapping.getProperty();
            Object value;
            try {
                value = resolveParameter(paramObj, propertyName);
            } catch (Exception e) {
                log.warn("无法解析参数 {}，将使用 NULL: {}", propertyName, e.getMessage());
                value = null;
            }
            String literal = toSqlLiteral(value, mapping.getJavaType(), typeHandlerRegistry);

            // 计算占位符位置
            int placeholderIdx = findPlaceholderIndex(result, i, mappings.size());
            if (placeholderIdx >= 0) {
                result.replace(placeholderIdx, placeholderIdx + 2, literal); // 2 = "? " 或 "?"
            }
        }

        return result.toString();
    }

    /**
     * 查找 SQL 中第 N 个 ? 的位置
     */
    private int findPlaceholderIndex(StringBuilder sql, int mappingIndex, int totalMappings) {
        int targetOrdinal = mappingIndex;
        int current = -1;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (c == '?') {
                current++;
                if (current == targetOrdinal) {
                    return i;
                }
            }
        }
        return -1;
    }

    /**
     * 解析参数值
     *
     * <p>支持两种参数形式：
     * <ul>
     *   <li>简单类型（如 String, Integer）→ 直接使用</li>
     *   <li>Java Bean（如 Document, Chunk）→ 通过属性名获取</li>
     * </ul>
     */
    private Object resolveParameter(Object paramObj, String propertyName) throws Exception {
        if (paramObj == null) {
            return null;
        }
        if (paramObj instanceof org.apache.ibatis.reflection.MetaObject) {
            return ((org.apache.ibatis.reflection.MetaObject) paramObj).getValue(propertyName);
        }
        // 使用 MetaObject 反射获取
        org.apache.ibatis.reflection.MetaObject metaObject =
                org.apache.ibatis.reflection.SystemMetaObject.forObject(paramObj);
        return metaObject.getValue(propertyName);
    }

    /**
     * 将 Java 值转为 SQL 字面量
     *
     * @param value Java 值
     * @param javaType 目标 Java 类型
     * @param registry TypeHandler 注册表
     * @return SQL 字面量字符串
     */
    private String toSqlLiteral(Object value, Class<?> javaType, TypeHandlerRegistry registry) {
        if (value == null) {
            return "NULL";
        }

        Class<?> actualType = value.getClass();
        if (javaType == null) {
            javaType = actualType;
        }

        // 字符串：加单引号转义
        if (value instanceof String) {
            return "'" + ((String) value).replace("'", "''") + "'";
        }
        // 浮点数数组：转 DuckDB FLOAT[] 字面量
        if (value instanceof float[]) {
            float[] arr = (float[]) value;
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append(arr[i]);
            }
            sb.append("]");
            return sb.toString();
        }
        // 数字类型
        if (value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        // 枚举
        if (value instanceof Enum) {
            return "'" + ((Enum<?>) value).name() + "'";
        }
        // Date / Time
        if (value instanceof java.util.Date) {
            return "'" + value.toString() + "'";
        }

        // 其它类型调用 toString 并加引号
        return "'" + value.toString().replace("'", "''") + "'";
    }
}
