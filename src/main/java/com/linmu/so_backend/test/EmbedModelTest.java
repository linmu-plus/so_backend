package com.linmu.so_backend.test;

import java.util.List;

import org.springframework.core.io.Resource;

import com.linmu.so_backend.ConfigLoader;
import com.linmu.so_backend.EmbedModel;
import com.openai.models.embeddings.CreateEmbeddingResponse;
import com.openai.models.embeddings.Embedding;


public class EmbedModelTest {
    /**
     * 主方法：运行 EmbedModel 示例
     *
     * <p>演示流程：
     * <ol>
     *   <li>加载配置</li>
     *   <li>创建 EmbedModel 实例</li>
     *   <li>为单个文本生成向量</li>
     *   <li>为多个文本批量生成向量</li>
     * </ol>
     */
    public static void main(String[] args) throws Exception {
        Resource resource = new org.springframework.core.io.ClassPathResource("setting.json");
        ConfigLoader configLoader = new ConfigLoader(resource);
        EmbedModel embedModel = new EmbedModel(configLoader);

        // ---- 示例 1：单个文本生成向量 ----
        System.out.println(">>> Example 1: Single text embedding");
        System.out.println();
        String singleText = "Hello, how are you today?";
        CreateEmbeddingResponse singleResponse = embedModel.embedSingle(singleText);
        embedModel.printEmbeddingInfo(singleResponse, singleText);

        // ---- 示例 2：批量文本生成向量 ----
        System.out.println(">>> Example 2: Batch text embedding");
        System.out.println();
        List<String> batchTexts = List.of(
                "The quick brown fox jumps over the lazy dog.",
                "Machine learning is transforming the world.",
                "Embeddings convert text into numerical vectors."
        );
        CreateEmbeddingResponse batchResponse = embedModel.embedBatch(batchTexts);
        System.out.println("Batch input: " + batchTexts.size() + " texts");
        for (int i = 0; i < batchTexts.size(); i++) {
            /*
             * 从批量响应中获取每个文本对应的向量。
             * 可以通过 index 将向量与输入文本对应。
             * 这里直接打印第一个（也是唯一一个）embedding 的信息。
             */
            Embedding embedding = batchResponse.data().get(i);
            System.out.println("  [" + i + "] \"" + batchTexts.get(i) + "\""
                    + " -> dimensions: " + embedding.embedding().size());
        }
        System.out.println();
        System.out.println("Model used: " + batchResponse.model());
        if (batchResponse.usage() != null) {
            System.out.println("Total tokens consumed: " + batchResponse.usage().totalTokens());
        }
    }
}
