package com.linmu.so_backend.test;

import com.linmu.so_backend.TextSplitter;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;

public class TextSplitterTest {
    public static void main(String[] args) throws Exception {
        // 读取测试文件
        String filePath = "docs\\testdocs\\autowired.md";
        String text = Files.readString(Path.of(filePath));

        // 使用基础分割器分割
        TextSplitter splitter = new TextSplitter();
        List<String> chunks = splitter.split(text);

        // 输出分割结果到控制台
        System.out.println("原始文本长度: " + text.length() + " 字符");
        System.out.println("分割后 chunk 数量: " + chunks.size());
        System.out.println("---");

        // 将分割结果存储到指定路径
        Path outputDir = Path.of("docs\\splitresult");
        Files.createDirectories(outputDir);

        for (int i = 0; i < chunks.size(); i++) {
            // 每个 chunk 保存为独立文件，文件名格式: chunk_001.txt
            String fileName = String.format("chunk_%03d.txt", i + 1);
            Path outputPath = outputDir.resolve(fileName);
            Files.writeString(outputPath, chunks.get(i));

            System.out.printf("[Chunk %d] (%d 字符) -> %s%n", i + 1, chunks.get(i).length(), outputPath);
        }

        System.out.println("---");
        System.out.println("分割结果已保存到: " + outputDir.toAbsolutePath());
    }
}
