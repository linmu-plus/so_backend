package com.linmu.so_backend.domain.pocketflow;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 线程安全的共享存储，封装 ConcurrentHashMap。
 * 提供类型安全的 get 方法，避免强制转换。
 */
public class SharedStore {
    private final Map<String, Object> data = new ConcurrentHashMap<>();

    /** 存储键值对，支持链式调用 */
    public SharedStore put(String key, Object value) {
        data.put(key, value);
        return this;
    }

    /** 获取键对应的值，支持类型转换 */
    public Object get(String key) {
        return data.get(key);
    }

     /** 类型安全的获取，使用时需提供期望的 Class 类型 */
    @SuppressWarnings("unchecked")
    public <T> T get(String key, Class<T> type) {
        return (T) data.get(key);
    }

     /** 检查键是否存在 */
    public boolean containsKey(String key) {
        return data.containsKey(key);
    }

     /** 删除键对应的对 */
    public void remove(String key) {
        data.remove(key);
    }

    public String toString() {
        return data.toString();
    }
}