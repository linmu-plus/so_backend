package com.linmu.so_backend;

import java.util.ArrayList;
import java.util.List;

/**
 * 通用文本分割器
 *
 * <p>基于递归字符分割策略（Recursive Character Splitting），
 * 适用于未知结构、未知语言、甚至多语言混合的纯文本文件。
 *
 * <p>分割优先级（从高到低）：
 * <ol>
 *   <li>双换行符（段落分隔）</li>
 *   <li>单换行符（行分隔）</li>
 *   <li>句号（句子分隔，兼容中英文）</li>
 *   <li>空格（单词分隔）</li>
 *   <li>字符级强制切分（保底）</li>
 * </ol>
 *
 * <p>每个 chunk 之间保留一定比例的重叠（overlap），以避免语义断裂。
 */
public class TextSplitter {

    /**
     * 默认 chunk 大小（字符数）
     */
    private static final int DEFAULT_CHUNK_SIZE = 1024;

    /**
     * 默认重叠大小（字符数）
     */
    private static final int DEFAULT_OVERLAP = DEFAULT_CHUNK_SIZE / 5;

    /**
     * 最小 chunk 大小，过小的碎片将被合并到前一个 chunk
     */
    private static final int MIN_CHUNK_SIZE = DEFAULT_CHUNK_SIZE / 50;

    /**
     * 递归分割使用的分隔符列表，按优先级从高到低排列
     * - "\n\n" : 段落分隔
     * - "\n"   : 行分隔
     * - "。"   : 中文句号
     * - "！"   : 中文感叹号
     * - "？"   : 中文问号
     * - "；"   : 中文分号
     * - ". "   : 英文句号（后跟空格，避免切到小数点等）
     * - "! "   : 英文感叹号
     * - "? "   : 英文问号
     * - "; "   : 英文分号
     * - " "    : 空格（单词分隔）
     */
    private static final String[] SEPARATORS = {
            "\n\n", "\n",
            "。", "！", "？", "；",
            ". ", "! ", "? ", "; ",
            " "
    };

    /**
     * chunk 大小（字符数）
     */
    private final int chunkSize;

    /**
     * 重叠大小（字符数）
     */
    private final int overlap;

    /**
     * 使用默认参数构造分割器
     * chunkSize = 1024, overlap = chunkSize / 5
     */
    public TextSplitter() {
        this(DEFAULT_CHUNK_SIZE, DEFAULT_OVERLAP);
    }

    /**
     * 自定义参数构造分割器
     *
     * @param chunkSize 每个 chunk 的最大字符数
     * @param overlap   相邻 chunk 之间的重叠字符数
     */
    public TextSplitter(int chunkSize, int overlap) {
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("chunkSize must be positive");
        }
        if (overlap < 0) {
            throw new IllegalArgumentException("overlap must be non-negative");
        }
        if (overlap >= chunkSize) {
            throw new IllegalArgumentException("overlap must be less than chunkSize");
        }
        this.chunkSize = chunkSize;
        this.overlap = overlap;
    }

    /**
     * 对文本进行分割，返回 chunk 列表
     *
     * <p>处理流程：
     * <ol>
     *   <li>预处理：去除首尾空白，统一换行符</li>
     *   <li>递归分割：按分隔符优先级逐级尝试</li>
     *   <li>合并碎片：将过小的 chunk 与相邻 chunk 合并</li>
     *   <li>添加重叠：通过滑动窗口实现 chunk 间重叠</li>
     *   <li>过滤：丢弃过短的碎片</li>
     * </ol>
     *
     * @param text 待分割的原始文本
     * @return 分割后的 chunk 列表
     */
    public List<String> split(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }

        // 1. 预处理：统一换行符，去除首尾空白
        String normalized = text.replaceAll("\r\n", "\n").replaceAll("\r", "\n").trim();

        // 2. 递归分割
        List<String> rawChunks = recursiveSplit(normalized, 0);

        // 3. 合并过小的碎片
        List<String> merged = mergeSmallChunks(rawChunks);

        // 4. 添加重叠
        List<String> overlapped = addOverlap(merged);

        // 5. 去除首尾空白后返回
        return overlapped.stream()
                .map(String::strip)
                .toList();
    }

    /**
     * 递归分割核心逻辑
     *
     * <p>从当前分隔符级别开始尝试分割文本：
     * <ul>
     *   <li>如果当前文本长度 <= chunkSize，直接返回</li>
     *   <li>用当前级别的分隔符分割，尝试合并为接近 chunkSize 的 chunk</li>
     *   <li>如果某个片段仍然超过 chunkSize，降级到下一级分隔符递归处理</li>
     *   <li>如果所有分隔符都用完，执行字符级强制切分</li>
     * </ul>
     *
     * @param text           待分割文本
     * @param separatorIndex 当前使用的分隔符索引
     * @return 分割后的文本片段列表
     */
    private List<String> recursiveSplit(String text, int separatorIndex) {
        List<String> result = new ArrayList<>();

        // 文本已经足够短，直接返回
        if (text.length() <= chunkSize) {
            result.add(text);
            return result;
        }

        // 所有分隔符都已用完，执行字符级强制切分
        if (separatorIndex >= SEPARATORS.length) {
            result.addAll(forceSplit(text));
            return result;
        }

        String separator = SEPARATORS[separatorIndex];

        // 用当前分隔符切分
        List<String> parts = splitBySeparator(text, separator);

        // 将切分后的片段合并为接近 chunkSize 的 chunk
        List<String> mergedParts = mergeParts(parts);

        // 对每个合并后的 chunk，如果仍然超长，降级递归处理
        for (String chunk : mergedParts) {
            if (chunk.length() > chunkSize) {
                result.addAll(recursiveSplit(chunk, separatorIndex + 1));
            } else {
                result.add(chunk);
            }
        }

        return result;
    }

    /**
     * 按指定分隔符切分文本，保留分隔符在片段末尾
     *
     * <p>保留分隔符是为了避免语义断裂（如句号留在句末）。
     *
     * @param text      待切分文本
     * @param separator 分隔符
     * @return 切分后的文本片段列表
     */
    private List<String> splitBySeparator(String text, String separator) {
        List<String> parts = new ArrayList<>();

        // 空格分隔符是特殊情况，需要按连续空格分割
        if (separator.equals(" ")) {
            String[] splits = text.split("(?<= )");
            for (String s : splits) {
                if (!s.isEmpty()) {
                    parts.add(s);
                }
            }
            return parts;
        }

        // 其他分隔符：保留分隔符在片段末尾
        int start = 0;
        int idx;
        while ((idx = text.indexOf(separator, start)) != -1) {
            // 分隔符包含在当前片段中
            String part = text.substring(start, idx + separator.length());
            if (!part.isEmpty()) {
                parts.add(part);
            }
            start = idx + separator.length();
        }

        // 处理最后一段（不含分隔符的尾部）
        if (start < text.length()) {
            String tail = text.substring(start);
            if (!tail.isEmpty()) {
                parts.add(tail);
            }
        }

        return parts;
    }

    /**
     * 将切分后的片段合并为接近 chunkSize 的 chunk
     *
     * <p>策略：贪心合并，只要合并后不超过 chunkSize 就继续合并，
     * 超过则开始新的 chunk。
     *
     * @param parts 切分后的文本片段列表
     * @return 合并后的 chunk 列表
     */
    private List<String> mergeParts(List<String> parts) {
        List<String> merged = new ArrayList<>();
        if (parts.isEmpty()) {
            return merged;
        }

        StringBuilder current = new StringBuilder(parts.get(0));

        for (int i = 1; i < parts.size(); i++) {
            String part = parts.get(i);
            // 如果合并后不超过 chunkSize，继续合并
            if (current.length() + part.length() <= chunkSize) {
                current.append(part);
            } else {
                // 当前 chunk 已满，保存并开始新的 chunk
                merged.add(current.toString());
                current = new StringBuilder(part);
            }
        }

        // 添加最后一个 chunk
        String last = current.toString();
        if (!last.isBlank()) {
            merged.add(last);
        }

        return merged;
    }

    /**
     * 字符级强制切分（保底方案）
     *
     * <p>当所有分隔符都无法将文本切到 chunkSize 以内时，
     * 直接按字符数强制切分。
     *
     * @param text 待切分文本
     * @return 切分后的文本片段列表
     */
    private List<String> forceSplit(String text) {
        List<String> result = new ArrayList<>();
        int step = chunkSize - overlap;

        for (int i = 0; i < text.length(); i += step) {
            int end = Math.min(i + chunkSize, text.length());
            String chunk = text.substring(i, end);
            if (!chunk.isBlank()) {
                result.add(chunk);
            }
        }

        return result;
    }

    /**
     * 合并过小的碎片
     *
     * <p>将长度小于 MIN_CHUNK_SIZE 的 chunk 与相邻 chunk 合并，
     * 优先与前一个 chunk 合并，避免产生无意义的碎片。
     *
     * @param chunks 原始 chunk 列表
     * @return 合并后的 chunk 列表
     */
    private List<String> mergeSmallChunks(List<String> chunks) {
        if (chunks.isEmpty()) {
            return chunks;
        }

        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder(chunks.get(0));

        for (int i = 1; i < chunks.size(); i++) {
            String chunk = chunks.get(i);

            // 如果当前 chunk 过小，合并到前一个 chunk（前提是合并后不超过 chunkSize 的 1.5 倍）
            if (chunk.length() < MIN_CHUNK_SIZE
                    && current.length() + chunk.length() <= chunkSize * 3 / 2) {
                current.append(chunk);
            } else {
                result.add(current.toString());
                current = new StringBuilder(chunk);
            }
        }

        String last = current.toString();
        if (!last.isBlank()) {
            result.add(last);
        }

        return result;
    }

    /**
     * 为 chunk 列表添加重叠
     *
     * <p>通过滑动窗口实现：每个 chunk 从前一个 chunk 的末尾取 overlap 长度的内容作为前缀，
     * 确保相邻 chunk 之间有语义重叠。
     *
     * @param chunks 原始 chunk 列表
     * @return 添加重叠后的 chunk 列表
     */
    private List<String> addOverlap(List<String> chunks) {
        if (chunks.isEmpty() || overlap == 0) {
            return chunks;
        }

        List<String> result = new ArrayList<>();

        for (int i = 0; i < chunks.size(); i++) {
            String chunk = chunks.get(i);

            // 从前一个 chunk 的末尾取 overlap 长度的内容
            if (i > 0) {
                String prevChunk = chunks.get(i - 1);
                int overlapStart = Math.max(0, prevChunk.length() - overlap);
                String overlapText = prevChunk.substring(overlapStart);
                chunk = overlapText + chunk;
            }

            result.add(chunk);
        }

        return result;
    }
}
