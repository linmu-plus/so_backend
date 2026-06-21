package com.linmu.so_backend.service.tools;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * 获取时间工具定义类
 *
 * <p>用于 OpenAI Function Calling（工具调用），定义了 "GetTime" 工具：
 * <ul>
 *   <li>工具名称：GetTime（由类名自动推导）</li>
 *   <li>工具描述：获取指定时区的当前时间</li>
 *   <li>参数 timezone：时区标识，如 "Asia/Shanghai"</li>
 * </ul>
 *
 * <p>SDK 会自动将该类的结构转换为 JSON Schema，供模型理解工具的用途和参数。
 * 模型在需要获取当前时间时，会生成包含 timezone 参数的调用请求。
 *
 * <p>生成的 JSON Schema 示例：
 * <pre>
 * {
 *     "name": "GetTime",
 *     "description": "获取指定时区的当前时间",
 *     "parameters": {
 *         "type": "object",
 *         "properties": {
 *             "timezone": {
 *                 "type": "string",
 *                 "description": "时区标识，如'Asia/Shanghai'、'America/New_York'"
 *             }
 *         },
 *         "required": ["timezone"]
 *     }
 * }
 * </pre>
 *
 * <p>使用流程：
 * <pre>
 * 1. 用户提问："现在纽约几点了？"
 * 2. 模型识别需要调用 GetTime 工具
 * 3. 模型生成调用参数：{"timezone": "America/New_York"}
 * 4. SDK 将 JSON 参数解析为 GetTime 实例
 * 5. 调用 execute() 方法获取当前时间
 * 6. 将结果返回给模型，模型生成最终回答
 * </pre>
 *
 * @see com.linmu.so_backend.pocketflow_example.tools.GetWeather
 * @see com.linmu.so_backend.pocketflow_example.tools.Calculator
 * @see com.linmu.so_backend.pocketflow_example.service.ToolCallService
 */
@JsonClassDescription("获取指定时区的当前时间")
public class GetTime {

    /**
     * 时区标识
     * 模型会根据用户提到的地点自动推断时区
     */
    @JsonPropertyDescription("时区标识，如'Asia/Shanghai'、'America/New_York'、'Europe/London'")
    public String timezone;

    /**
     * 默认构造函数
     * SDK 解析 JSON 参数时需要无参构造函数
     */
    public GetTime() {}

    /**
     * 执行时间查询
     *
     * <p>根据指定的时区获取当前时间：
     * <ol>
     *   <li>使用 Java 的 ZoneId 解析时区标识</li>
     *   <li>获取该时区的当前时间</li>
     *   <li>格式化为 "yyyy-MM-dd HH:mm:ss" 格式</li>
     * </ol>
     *
     * <p>常见时区标识：
     * <ul>
     *   <li>Asia/Shanghai - 中国标准时间 (UTC+8)</li>
     *   <li>America/New_York - 美国东部时间 (UTC-5/-4)</li>
     *   <li>Europe/London - 英国时间 (UTC+0/+1)</li>
     *   <li>Asia/Tokyo - 日本标准时间 (UTC+9)</li>
     * </ul>
     *
     * @return 格式化的当前时间字符串
     */
    public String execute() {
        try {
            /* 解析时区标识，如果无效则默认使用亚洲/上海 */
            ZoneId zoneId;
            if (timezone == null || timezone.isBlank()) {
                zoneId = ZoneId.of("Asia/Shanghai");
            } else {
                zoneId = ZoneId.of(timezone);
            }

            /* 获取指定时区的当前时间并格式化 */
            LocalDateTime now = LocalDateTime.now(zoneId);
            DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

            return String.format("当前时间（%s）：%s", zoneId.getId(), now.format(formatter));
        } catch (Exception e) {
            /* 时区标识无效时返回错误信息 */
            return "无效的时区标识：" + timezone + "，请使用标准时区标识，如 'Asia/Shanghai'";
        }
    }
}
