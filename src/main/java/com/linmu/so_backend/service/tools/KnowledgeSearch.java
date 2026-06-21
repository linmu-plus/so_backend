package com.linmu.so_backend.service.tools;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 知识库检索工具定义类
 *
 * <p>用于 OpenAI Function Calling（工具调用），定义了 "KnowledgeSearch" 工具。
 * 该工具封装了 RAG（Retrieval-Augmented Generation）检索能力，
 * 允许 Agent 在对话过程中主动检索知识库中的相关文档片段。
 *
 * <p>工具名称：KnowledgeSearch（由类名自动推导）
 *
 * <p>生成的 JSON Schema 示例：
 * <pre>
 * {
 *     "name": "KnowledgeSearch",
 *     "description": "在知识库中检索与查询文本最相关的文档片段...",
 *     "parameters": {
 *         "type": "object",
 *         "properties": {
 *             "query": {
 *                 "type": "string",
 *                 "description": "查询文本，用自然语言描述要检索的内容"
 *             },
 *             "topK": {
 *                 "type": "integer",
 *                 "description": "返回结果数量，默认5，建议3~10"
 *             }
 *         },
 *         "required": ["query"]
 *     }
 * }
 * </pre>
 *
 * <p>使用流程：
 * <pre>
 * 1. 用户提问："测试金字塔是什么？"
 * 2. 模型识别需要检索知识库
 * 3. 模型生成调用参数：{"query": "测试金字塔", "topK": 3}
 * 4. SDK 将 JSON 参数解析为 KnowledgeSearch 实例
 * 5. AgentService 调用 RagQueryService.search() 执行向量检索
 * 6. 将检索结果格式化后返回给模型
 * 7. 模型基于检索结果生成最终回答
 * </pre>
 *
 * <p>注意：该类仅作为参数持有者，实际检索逻辑由
 * {@link com.linmu.so_backend.service.RagQueryService} 实现，
 * 在 {@link com.linmu.so_backend.service.AgentService#executeTool} 中调用。
 *
 * @see com.linmu.so_backend.service.RagQueryService
 */
@JsonClassDescription(
        "在知识库中检索与查询文本最相关的文档片段。"
        + "当用户询问知识库中的内容（如已上传的文档、资料等）时使用此工具。"
        + "传入自然语言查询文本，返回最相关的文档片段及其来源信息。"
)
public class KnowledgeSearch {

    /**
     * 查询文本
     *
     * <p>用自然语言描述要检索的内容。系统会将此文本向量化，
     * 在知识库中执行余弦相似度检索，返回最相关的文档片段。
     *
     * <p>示例：
     * <ul>
     *   <li>"测试金字塔是什么"</li>
     *   <li>"如何配置数据库连接"</li>
     *   <li>"项目中的安全策略"</li>
     * </ul>
     */
    @JsonPropertyDescription("查询文本，用自然语言描述要检索的内容")
    public String query;

    /**
     * 返回结果数量
     *
     * <p>指定返回最相关的 N 个文档片段。建议值 3~10：
     * <ul>
     *   <li>3 - 精准检索，只返回最相关的结果</li>
     *   <li>5 - 默认值，平衡精准度和覆盖范围</li>
     *   <li>10 - 广泛检索，覆盖更多相关内容</li>
     * </ul>
     *
     * <p>范围限制：1~100，超出范围会被自动调整。
     */
    @JsonPropertyDescription("返回结果数量，默认5，建议3~10")
    public Integer topK;

    /**
     * 默认构造函数
     * SDK 解析 JSON 参数时需要无参构造函数
     */
    public KnowledgeSearch() {}
}
