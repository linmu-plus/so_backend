package com.linmu.so_backend.domain.pocketflow;

import java.util.ArrayList;
import java.util.List;

import com.linmu.so_backend.domain.pocketflow.Node;
import com.linmu.so_backend.domain.pocketflow.SharedStore;

/**
 * 批量处理节点：prep 返回 List<T>，processItem 处理单个元素，post 接收 List<R>。
 * @param <T> 单个输入项的类型
 * @param <R> 单个输出结果的类型
 */
public abstract class BatchNode<T, R> extends Node<List<T>, List<R>, R> {

    /**
     * 新增：单 Item 处理失败时的降级方法
     * 默认行为是抛出异常（即中断整个批次），子类可覆写此方法实现优雅降级（如返回 null 或默认值）
     */
    protected R processItemFallback(T item, Exception e) throws Exception {
        throw e; 
    }

    /**
     * 新增：处理单个元素的方法。子类必须实现此方法来处理单个 item。
     * 这替代了原来需要直接实现 exec(List<T>) 的方式。
     */
    protected abstract R processItem(T item) throws Exception;

    /**
     * 子类需实现 prep 返回待处理的列表。
     */
    @Override
    protected abstract List<T> prep(SharedStore shared);

    /**
     * 禁用用户直接实现 exec(List<T>)，强制使用 processItem(T)
     */
    @Override
    protected final List<R> exec(List<T> prepRes) {
        // return null;
        throw new UnsupportedOperationException("Use processItem() instead");
    }

    /**
     * 针对单个 Item 的重试逻辑。
     * 复刻了 Node.executeInternal 的逻辑，但作用于单个 item。
     */
    private R executeItemWithRetry(T item) throws Exception {
        Exception lastException = null;
        for (int retry = 0; retry < maxRetries; retry++) {
            try {
                return processItem(item);
            } catch (Exception e) {
                lastException = e;
                log.debug("Item execution attempt {} failed: {}", retry + 1, e.getMessage());
                if (retry == maxRetries - 1) {
                    // 最后一次重试失败，可以抛出异常中断整个批次，或者降级
                    // 最后一次重试失败，调用单 Item 的 fallback，而不是直接抛出异常
                    return processItemFallback(item, e);
                }
                if (waitMillis > 0) {
                    try {
                        Thread.sleep(waitMillis);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException("Interrupted during retry wait", ie);
                    }
                }
            }
        }
        throw new RuntimeException("Unreachable", lastException);
    }

    /**
     * 重写执行逻辑：遍历 items，对每个 item 独立执行带有重试机制的流程。
     */
    @Override
    protected List<R> executeInternal(List<T> items) throws Exception {
        if (items == null || items.isEmpty()) {
            return new ArrayList<>();
        }
        
        List<R> results = new ArrayList<>(items.size());
        for (T item : items) {
            // 对每个 item 单独执行重试逻辑
            results.add(executeItemWithRetry(item));
        }
        return results;
    }
}