package com.linmu.so_backend.service.tools;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 获取当前位置工具定义类
 *
 * <p>用于 OpenAI Function Calling（工具调用），定义了 "GetLocation" 工具：
 * <ul>
 *   <li>工具名称：GetLocation（由类名自动推导）</li>
 *   <li>工具描述：获取当前位置信息</li>
 *   <li>参数：无</li>
 * </ul>
 *
 * <p>SDK 会自动将该类的结构转换为 JSON Schema。
 * 由于是无参数工具，properties 中包含一个占位字段。
 */
@JsonClassDescription("获取当前位置信息")
public class GetLocation {

    /**
     * 占位参数
     *
     * <p>SDK 要求 properties 不能为空，因此添加一个占位字段。
     * 该字段在实际执行中不使用。
     */
    @JsonPropertyDescription("占位参数，实际执行时不使用")
    public String placeholder;

    /**
     * 默认构造函数
     * SDK 解析 JSON 参数时需要无参构造函数
     */
    public GetLocation() {}

    /**
     * 执行位置查询
     *
     * <p>这是一个模拟实现，返回预设的位置数据。
     * 在实际应用中，这里应该调用设备定位 API 或 IP 定位服务。
     *
     * @return 当前位置信息
     */
    public String execute() {
        return "当前位置：北京";
    }
}
