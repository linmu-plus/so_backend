package com.linmu.so_backend.domain.pocketflow;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.Map;
// import java.util.Optional;

/**
 * 所有节点和流程的基类。
 * 提供参数、后继边、三阶段执行框架。
 * @param <P> prep 返回类型
 * @param <E> exec 返回类型
 * @param <R> post 返回类型（动作字符串）
 */
public abstract class BaseNode<P, E, R> {
    protected static final Logger log = LoggerFactory.getLogger(BaseNode.class);
    
    protected Map<String, Object> params = new LinkedHashMap<>();
    protected Map<String, BaseNode<?, ?, ?>> successors = new LinkedHashMap<>();

    /** 设置节点参数，通常在 Flow 编排时调用。 */
    public void setParams(Map<String, Object> params) {
        // 防御性拷贝，确保每个节点拥有独立的参数副本
        this.params = new LinkedHashMap<>(params); 
    }

    /**
     * 添加一条从当前节点到目标节点的边，由 action 触发。
     * @return 目标节点，便于链式调用
     */
    public BaseNode<?, ?, ?> next(BaseNode<?, ?, ?> node, String action) {
        if (successors.containsKey(action)) {
            log.warn("Overwriting successor for action '{}'", action);
        }
        successors.put(action, node);
        return node;
    }

    /** 默认动作的快捷方式。 */
    public BaseNode<?, ?, ?> then(BaseNode<?, ?, ?> node) {
        return next(node, "default");
    }

    /** 用于条件连接：node.on("action").then(nextNode) */
    public ConditionalTransition on(String action) {
        return new ConditionalTransition(this, action);
    }

    /** 准备阶段：读取共享存储，返回 prep_res。 */
    protected abstract P prep(SharedStore shared);
    /** 执行阶段：基于 prep_res 进行实际计算，返回 exec_res。 */
    protected abstract E exec(P prepRes);
    /** 后处理阶段：写入共享存储，返回动作字符串。 */
    protected abstract R post(SharedStore shared, P prepRes, E execRes);

    /** 内部执行，默认直接调用 exec。子类可覆盖实现重试/异步。 */
    protected E executeInternal(P prepRes) throws Exception {
            return exec(prepRes);
    }

    /** 内部运行单个节点的完整三阶段。 */
    protected R runInternal(SharedStore shared) throws Exception {
        P prepRes = prep(shared);
        E execRes = executeInternal(prepRes);
        return post(shared, prepRes, execRes);
    }

    /** 公开运行方法，如果节点有后继会发出警告，因为单独运行节点不会执行后继。 */
    public R run(SharedStore shared) throws Exception {
        if (!successors.isEmpty()) {
            log.warn("Node won't run successors. Use Flow.");
        }
        return runInternal(shared);
    }

    /** 辅助类，模拟 node - "action" 语法 */
    public static class ConditionalTransition {
        private final BaseNode<?, ?, ?> source;
        private final String action;

        public ConditionalTransition(BaseNode<?, ?, ?> source, String action) {
            this.source = source;
            this.action = action;
        }

        public BaseNode<?, ?, ?> then(BaseNode<?, ?, ?> target) {
            return source.next(target, action);
        }
    }

    /**
     * 创建当前节点的浅拷贝。
     * 模拟 Python 的 copy.copy() 行为，确保 Flow 循环运行时状态不污染图定义。
     * 重要约束：所有 Node 子类必须提供一个无参构造器！
     */
    @SuppressWarnings("unchecked")
    protected BaseNode<P, E, R> shallowCopy() {
        try {
            // 1. 通过无参构造器创建新实例
            BaseNode<P, E, R> clone = (BaseNode<P, E, R>) this.getClass().getDeclaredConstructor().newInstance();
            // 2. 递归拷贝字段（包括子类字段）
            copyFields(this, clone, this.getClass());
            return clone;
        } catch (NoSuchMethodException e) {
            throw new RuntimeException("Failed to copy node: " + this.getClass().getName() + ". Ensure it has a no-arg constructor.", e);
        } catch (Exception e) {
            throw new RuntimeException("Failed to copy node: " + this.getClass().getName(), e);
        }
    }

    /**
     * 递归复制类及其父类的所有非静态、非final字段
     */
    private static void copyFields(Object src, Object dest, Class<?> clazz) throws IllegalAccessException {
        if (clazz == Object.class || clazz == null) return;
        
        for (Field f : clazz.getDeclaredFields()) {
            int mod = f.getModifiers();
            // 跳过静态字段（属于类）和 final 字段（不可修改）
            if (Modifier.isStatic(mod) || Modifier.isFinal(mod)) continue;
            
            f.setAccessible(true);
            f.set(dest, f.get(src)); // 浅拷贝：直接复制引用
        }
        // 递归处理父类
        copyFields(src, dest, clazz.getSuperclass());
    }
}