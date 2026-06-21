package com.linmu.so_backend.service.tools;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 获取天气工具定义类
 *
 * <p>用于 OpenAI Function Calling（工具调用），定义了 "GetWeather" 工具：
 * <ul>
 *   <li>工具名称：GetWeather（由类名自动推导）</li>
 *   <li>工具描述：获取指定城市的天气信息</li>
 *   <li>参数 city：城市名称</li>
 * </ul>
 *
 * <p>SDK 会自动将该类的结构转换为 JSON Schema，供模型理解工具的用途和参数。
 * 模型在需要获取天气信息时，会生成包含 city 参数的调用请求。
 *
 * <p>生成的 JSON Schema 示例：
 * <pre>
 * {
 *     "name": "GetWeather",
 *     "description": "获取指定城市的天气信息",
 *     "parameters": {
 *         "type": "object",
 *         "properties": {
 *             "city": {
 *                 "type": "string",
 *                 "description": "城市名称，如'北京'、'上海'"
 *             }
 *         },
 *         "required": ["city"]
 *     }
 * }
 * </pre>
 *
 * <p>使用流程：
 * <pre>
 * 1. 用户提问："北京今天天气怎么样？"
 * 2. 模型识别需要调用 GetWeather 工具
 * 3. 模型生成调用参数：{"city": "北京"}
 * 4. SDK 将 JSON 参数解析为 GetWeather 实例
 * 5. 调用 execute() 方法获取天气数据
 * 6. 将结果返回给模型，模型生成最终回答
 * </pre>
 *
 * @see com.linmu.so_backend.pocketflow_example.tools.Calculator
 * @see com.linmu.so_backend.pocketflow_example.tools.GetTime
 * @see com.linmu.so_backend.pocketflow_example.service.ToolCallService
 */
@JsonClassDescription("获取指定城市的天气信息")
public class GetWeather {

    /**
     * 城市名称
     * 模型会根据用户的问题自动填充此字段
     */
    @JsonPropertyDescription("城市名称，如'北京'、'上海'")
    public String city;

    /**
     * 默认构造函数
     * SDK 解析 JSON 参数时需要无参构造函数
     */
    public GetWeather() {}

    /**
     * 执行天气查询
     *
     * <p>这是一个模拟实现，返回预设的天气数据。
     * 在实际应用中，这里应该调用真实的天气 API（如和风天气、OpenWeatherMap 等）。
     *
     * <p>模拟数据规则：
     * <ul>
     *   <li>北京 → 晴天，25°C</li>
     *   <li>上海 → 多云，28°C</li>
     *   <li>广州 → 雷阵雨，32°C</li>
     *   <li>其他城市 → 晴间多云，22°C</li>
     * </ul>
     *
     * @return 天气信息字符串
     */
    public String execute() {
        /* 模拟天气数据，实际应用中应调用真实天气 API */
        if (city == null || city.isBlank()) {
            return "请提供城市名称";
        }

        return switch (city) {
            case "北京" -> "晴天，25°C，湿度45%，北风3级";
            case "上海" -> "多云，28°C，湿度65%，东南风2级";
            case "广州" -> "雷阵雨，32°C，湿度80%，南风4级";
            case "深圳" -> "阵雨，30°C，湿度75%，南风3级";
            case "成都" -> "阴天，20°C，湿度55%，微风";
            case "杭州" -> "小雨，23°C，湿度70%，东风2级";
            default -> "晴间多云，22°C，湿度50%，微风";
        };
    }
}
