package com.linmu.so_backend;

import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.models.embeddings.CreateEmbeddingResponse;
import com.openai.models.embeddings.Embedding;
import com.openai.models.embeddings.EmbeddingCreateParams;

import java.util.List;

/**
 * Embedding 示例类（独立运行）
 *
 * <p>演示如何使用 OpenAI Java SDK 调用 Embedding API 生成文本向量。
 * 支持以下功能：
 * <ul>
 *   <li>单个文本生成向量</li>
 *   <li>批量文本生成向量</li>
 *   <li>查看向量维度、token 消耗等信息</li>
 * </ul>
 *
 * <p>配置来源：src/main/resources/setting.json
 *
 * <p>运行方式：直接运行 main 方法
 *
 * @see com.linmu.so_backend.openai_sdk_example.ConfigLoader
 * @see com.openai.models.embeddings.EmbeddingCreateParams
 * @see com.openai.models.embeddings.CreateEmbeddingResponse
 * @see com.openai.models.embeddings.Embedding
 */
public class EmbedModel {

    private final OpenAIClient client;
    private final String modelName;

    /**
     * 构造函数，使用配置初始化 Embedding 客户端
     *
     * @param config 配置加载器，从 setting.json 读取 Embedding 相关配置
     */
    public EmbedModel(ConfigLoader config) {
        /*
         * 构建 OpenAI 客户端：
         * - baseUrl: 从配置读取 Embedding API 地址（如 http://localhost:11434）
         * - apiKey: 从配置读取 Embedding API 密钥
         *
         * 注意：这里使用 Embedding 的独立配置，因为 Embedding 服务可能
         * 与 LLM 聊天服务运行在不同的地址上（如本地 Ollama 服务）。
         */
        this.client = OpenAIOkHttpClient.builder()
                .baseUrl(config.getValue("EMBEDDING_BASE_URL"))
                .apiKey(config.getValue("EMBEDDING_API_KEY"))
                .build();
        this.modelName = config.getValue("EMBEDDING_MODEL_NAME");
    }

    /**
     * 为单个文本生成向量
     *
     * <p>将输入文本转换为向量表示：通过构建 EmbeddingCreateParams，
     * 指定输入的文本内容和模型名称，然后调用 API 获取向量结果。
     *
     * @param text 输入文本
     * @return Embedding API 返回的完整响应对象
     */
    public CreateEmbeddingResponse embedSingle(String text) {
        /*
         * 构建 Embedding 请求参数：
         * - input: 要生成向量的文本内容
         *   （使用 input(String) 方法设置单个字符串输入）
         * - model: 使用的 Embedding 模型名称
         *   （从 setting.json 配置读取，如 "qwen3-embedding:0.6b"）
         */
        EmbeddingCreateParams params = EmbeddingCreateParams.builder()
                .input(text)
                .model(modelName)
                .build();

        /*
         * 调用 Embedding API 生成向量：
         * client.embeddings().create(params) 返回 CreateEmbeddingResponse，
         * 其中包含 data（向量列表）、model（模型名称）、usage（用量统计）等信息。
         */
        return client.embeddings().create(params);
    }

    /**
     * 为多个文本批量生成向量
     *
     * <p>在一次 API 调用中为多个文本生成向量，
     * 相比多次单独调用更加高效。
     *
     * @param texts 文本列表
     * @return Embedding API 返回的完整响应对象
     */
    public CreateEmbeddingResponse embedBatch(List<String> texts) {
        /*
         * 使用 inputOfArrayOfStrings 方法设置批量文本输入。
         * 批量输入时，响应中的每个 Embedding 对象通过 index 字段
         * 与输入文本一一对应。
         */
        EmbeddingCreateParams params = EmbeddingCreateParams.builder()
                .inputOfArrayOfStrings(texts)
                .model(modelName)
                .build();

        return client.embeddings().create(params);
    }

    /**
     * 打印单个文本的向量信息
     *
     * <p>从响应中提取向量数据并格式化输出，包括：
     * <ul>
     *   <li>向量维度（向量列表的长度）</li>
     *   <li>前 5 个元素（预览）</li>
     *   <li>消耗的 token 数</li>
     * </ul>
     *
     * @param response Embedding API 响应
     * @param inputText 原始输入文本
     */
    public void printEmbeddingInfo(CreateEmbeddingResponse response, String inputText) {
        /*
         * 从响应中提取数据：
         * - data(): 返回 List<Embedding>，包含所有生成的向量
         * - usage(): 返回 Usage 对象，包含 token 统计信息
         */
        List<Embedding> embeddings = response.data();
        CreateEmbeddingResponse.Usage usage = response.usage();

        System.out.println("=== Embedding Result ===");
        System.out.println("Input text: \"" + inputText + "\"");
        System.out.println("Model: " + response.model());
        System.out.println("Number of embeddings: " + embeddings.size());

        for (int i = 0; i < embeddings.size(); i++) {
            Embedding embedding = embeddings.get(i);
            /*
             * embedding.embedding() 返回 List<Float> 类型的向量，
             * 长度取决于模型（如 qwen3-embedding:0.6b 为 1024 维）。
             */
            List<Float> vector = embedding.embedding();
            int dimensions = vector.size();

            System.out.println("  [" + i + "] Index: " + embedding.index()
                    + ", Dimensions: " + dimensions);

            /*
             * 打印向量的前 5 个元素作为预览。
             * 完整的向量可用于相似度计算（余弦相似度等）。
             */
            if (dimensions > 0) {
                System.out.print("      First 5 values: [");
                int previewCount = Math.min(5, dimensions);
                for (int j = 0; j < previewCount; j++) {
                    System.out.print(String.format("%.6f", vector.get(j)));
                    if (j < previewCount - 1) {
                        System.out.print(", ");
                    }
                }
                System.out.println(dimensions > 5 ? ", ...]" : "]");
            }
        }

        if (usage != null) {
            System.out.println("Token usage - Prompt: " + usage.promptTokens()
                    + ", Total: " + usage.totalTokens());
        }
        System.out.println();
    }
}
