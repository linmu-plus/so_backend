package com.linmu.so_backend.domain.pocketflow;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 流程：编排一组节点，根据动作进行状态转移。
 * @param <P> prep 返回类型（Flow 通常为 null）
 * @param <R> post 返回类型（最终动作）
 */
public class Flow<P, R> extends BaseNode<P, Object, R> {
    protected BaseNode<?, ?, ?> startNode;

    public Flow() {}
    public Flow(BaseNode<?, ?, ?> startNode) { this.startNode = startNode; }

    public void setStartNode(BaseNode<?, ?, ?> startNode) { this.startNode = startNode; }

    public BaseNode<?, ?, ?> getStartNode() { return startNode; }

    /** 根据当前节点和动作返回下一节点，不存在则返回 Optional.empty()。 */
    protected Optional<BaseNode<?, ?, ?>> getNextNode(BaseNode<?, ?, ?> curr, Object action) {
        String act = (action != null) ? action.toString() : "default";
        BaseNode<?, ?, ?> next = curr.successors.get(act);
        if (next == null && !curr.successors.isEmpty()) {
            log.warn("Flow ends: action '{}' not found in {}", act, curr.successors.keySet());
        }
        return Optional.ofNullable(next);
    }

    /**
     * 核心编排器：循环执行节点直到没有后继。
     * @param params 节点参数
     * @return 最后一个节点的动作
     */
    protected Object orchestrate(SharedStore shared, Map<String, Object> params) throws Exception {
        // 拷贝起始节点，防止状态污染
        BaseNode<?, ?, ?> current = startNode.shallowCopy();
        Map<String, Object> effectiveParams = new HashMap<>();
        if (params != null && !params.isEmpty()) effectiveParams.putAll(params);
        else effectiveParams.putAll(this.params);

        Object lastAction = null;
        while (current != null) {
            current.setParams(effectiveParams);
            lastAction = current.runInternal(shared);
            // 利用 Optional.map，如果节点存在则 shallowCopy，否则返回 null
            current = getNextNode(current, lastAction).map(BaseNode::shallowCopy).orElse(null);
        }
        return lastAction;
    }

    @Override
    protected P prep(SharedStore shared) { return null; }  // Flow 通常不需要 prep

    @Override
    protected final Object exec(P prepRes) {
        throw new UnsupportedOperationException("Flow does not use exec()");
    }

    @Override
    protected R post(SharedStore shared, P prepRes, Object execRes) {
        @SuppressWarnings("unchecked")
        R result = (R) execRes;
        return result;
    }

    @Override
    protected R runInternal(SharedStore shared) throws Exception {
        P prepRes = prep(shared);
        Object execRes = orchestrate(shared, null);
        return post(shared, prepRes, execRes);
    }

    @Override
    public R run(SharedStore shared) throws Exception {
        return runInternal(shared);
    }
}