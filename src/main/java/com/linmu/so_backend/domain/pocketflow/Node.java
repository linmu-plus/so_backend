package com.linmu.so_backend.domain.pocketflow;

/**
 * 支持重试和降级（fallback）的节点。
 * @param <P> prep 返回类型
 * @param <E> exec 返回类型
 * @param <R> post 返回类型
 */
public abstract class Node<P, E, R> extends BaseNode<P, E, R> {
    protected final int maxRetries;      // 最大尝试次数（含首次）
    protected final long waitMillis;     // 重试间隔（毫秒）
    protected int currentRetry = 0;      // 当前重试计数（0-based）

    public Node() {
        this(1, 0);
    }

    public Node(int maxRetries, long waitMillis) {
        this.maxRetries = maxRetries;
        this.waitMillis = waitMillis;
    }

    /**
     * 当所有重试失败时调用，可返回默认值或重新抛出异常。
     */
    protected E execFallback(P prepRes, Exception e) throws Exception {
        throw e;
    }

    @Override
    protected E executeInternal(P prepRes) throws Exception {
        Exception lastException = null;
        // 重试执行
        for (currentRetry = 0; currentRetry < maxRetries; currentRetry++) {
            try {
                return exec(prepRes);
            } catch (Exception e) {
                lastException = e;
                log.debug("Execution attempt {} failed: {}", currentRetry + 1, e.getMessage());
                
                if (currentRetry == maxRetries - 1) {
                    return execFallback(prepRes, e);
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
        // Unreachable
        throw new RuntimeException("Unreachable", lastException);
    }
}