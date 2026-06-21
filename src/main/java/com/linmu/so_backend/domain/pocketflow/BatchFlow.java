package com.linmu.so_backend.domain.pocketflow;

import java.util.*;

import com.linmu.so_backend.domain.pocketflow.Flow;
import com.linmu.so_backend.domain.pocketflow.SharedStore;

/**
 * 批处理流程：prep 返回参数字典列表，对每一组参数运行一次子流程。
 * @param <R> post 返回类型
 */
public abstract class BatchFlow<R> extends Flow<List<Map<String, Object>>, R> {

    @Override
    protected R runInternal(SharedStore shared) throws Exception {
        List<Map<String, Object>> batchParams = prep(shared);
        if (batchParams == null) batchParams = Collections.emptyList();

        for (Map<String, Object> bp : batchParams) {
            Map<String, Object> merged = new HashMap<>();
            merged.putAll(this.params);
            merged.putAll(bp);
            orchestrate(shared, merged);   // 执行一次子流程
        }
        return post(shared, batchParams, null);
    }

    /**
     * 子类必须实现 prep 返回参数列表。
     */
    @Override
    protected abstract List<Map<String, Object>> prep(SharedStore shared);

    /**
     * 可选覆写，对所有批次执行完成后进行后处理。
     * @param prepRes prep 返回的参数列表
     * @param execRes 固定为 null
     */
    protected R post(SharedStore shared, List<Map<String, Object>> prepRes, Void execRes) {
        return null;
    }
}