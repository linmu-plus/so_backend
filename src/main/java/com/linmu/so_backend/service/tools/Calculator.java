package com.linmu.so_backend.service.tools;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 计算器工具定义类
 *
 * <p>用于 OpenAI Function Calling（工具调用），定义了 "Calculator" 工具：
 * <ul>
 *   <li>工具名称：Calculator（由类名自动推导）</li>
 *   <li>工具描述：执行基本的数学计算</li>
 *   <li>参数 operand1：第一个操作数</li>
 *   <li>参数 operand2：第二个操作数</li>
 *   <li>参数 operator：运算符（add/subtract/multiply/divide）</li>
 * </ul>
 *
 * <p>SDK 会自动将该类的结构转换为 JSON Schema，供模型理解工具的用途和参数。
 * 模型在需要进行数学计算时，会生成包含操作数和运算符的调用请求。
 *
 * <p>生成的 JSON Schema 示例：
 * <pre>
 * {
 *     "name": "Calculator",
 *     "description": "执行基本的数学计算",
 *     "parameters": {
 *         "type": "object",
 *         "properties": {
 *             "operand1": {
 *                 "type": "number",
 *                 "description": "第一个操作数"
 *             },
 *             "operand2": {
 *                 "type": "number",
 *                 "description": "第二个操作数"
 *             },
 *             "operator": {
 *                 "type": "string",
 *                 "description": "运算符：add(加)、subtract(减)、multiply(乘)、divide(除)"
 *             }
 *         },
 *         "required": ["operand1", "operand2", "operator"]
 *     }
 * }
 * </pre>
 *
 * <p>使用流程：
 * <pre>
 * 1. 用户提问："123乘以456等于多少？"
 * 2. 模型识别需要调用 Calculator 工具
 * 3. 模型生成调用参数：{"operand1": 123, "operand2": 456, "operator": "multiply"}
 * 4. SDK 将 JSON 参数解析为 Calculator 实例
 * 5. 调用 execute() 方法执行计算
 * 6. 将结果返回给模型，模型生成最终回答
 * </pre>
 *
 * @see com.linmu.so_backend.pocketflow_example.tools.GetWeather
 * @see com.linmu.so_backend.pocketflow_example.tools.GetTime
 * @see com.linmu.so_backend.pocketflow_example.service.ToolCallService
 */
@JsonClassDescription("执行基本的数学计算")
public class Calculator {

    /**
     * 第一个操作数
     * 模型会根据用户的问题自动提取数值
     */
    @JsonPropertyDescription("第一个操作数")
    public double operand1;

    /**
     * 第二个操作数
     * 模型会根据用户的问题自动提取数值
     */
    @JsonPropertyDescription("第二个操作数")
    public double operand2;

    /**
     * 运算符
     * 模型会根据用户的表达自动选择合适的运算符
     */
    @JsonPropertyDescription("运算符：add(加)、subtract(减)、multiply(乘)、divide(除)")
    public String operator;

    /**
     * 默认构造函数
     * SDK 解析 JSON 参数时需要无参构造函数
     */
    public Calculator() {}

    /**
     * 执行数学计算
     *
     * <p>根据运算符执行对应的数学运算：
     * <ul>
     *   <li>add - 加法</li>
     *   <li>subtract - 减法</li>
     *   <li>multiply - 乘法</li>
     *   <li>divide - 除法（检查除数是否为零）</li>
     * </ul>
     *
     * @return 计算结果字符串
     */
    public String execute() {
        double result;
        switch (operator) {
            case "add":
                result = operand1 + operand2;
                break;
            case "subtract":
                result = operand1 - operand2;
                break;
            case "multiply":
                result = operand1 * operand2;
                break;
            case "divide":
                /* 除法需要检查除数是否为零 */
                if (operand2 == 0) {
                    return "错误：除数不能为零";
                }
                result = operand1 / operand2;
                break;
            default:
                return "错误：不支持的运算符 '" + operator + "'，支持：add、subtract、multiply、divide";
        }

        /*
         * 格式化结果：
         * 如果结果是整数则不显示小数点，否则保留合理精度
         */
        if (result == (long) result) {
            return String.format("%s %s %s = %d",
                    formatNumber(operand1), operatorDisplayName(), formatNumber(operand2), (long) result);
        } else {
            return String.format("%s %s %s = %.4f",
                    formatNumber(operand1), operatorDisplayName(), formatNumber(operand2), result);
        }
    }

    /**
     * 获取运算符的中文显示名称
     *
     * @return 运算符的中文显示名称
     */
    private String operatorDisplayName() {
        return switch (operator) {
            case "add" -> "+";
            case "subtract" -> "-";
            case "multiply" -> "×";
            case "divide" -> "÷";
            default -> operator;
        };
    }

    /**
     * 格式化数字显示
     * 整数不显示小数点，浮点数保留原始精度
     *
     * @param n 要格式化的数字
     * @return 格式化后的字符串
     */
    private String formatNumber(double n) {
        if (n == (long) n) {
            return String.valueOf((long) n);
        }
        return String.valueOf(n);
    }
}
