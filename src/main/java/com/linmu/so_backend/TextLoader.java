package com.linmu.so_backend;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * TextLoader类用于从本地文件系统读取文本文件内容
 */
public class TextLoader {

    /**
     * 从指定路径读取文本文件内容并返回
     *
     * @param filePath 文件的完整路径（字符串形式）
     * @return 文件内容作为字符串返回
     * @throws IOException 如果文件不存在或读取失败时抛出异常
     */
    public static String loadText(String filePath) throws IOException {
        // 将字符串路径转换为Path对象
        Path path = Paths.get(filePath);
        // 读取文件所有内容并转换为字符串
        return new String(Files.readAllBytes(path), "UTF-8");
    }
}
