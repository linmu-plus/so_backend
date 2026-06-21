package com.linmu.so_backend.service;

import com.linmu.so_backend.repository.MemoryRepository;
import com.linmu.so_backend.repository.model.Conversation;
import com.linmu.so_backend.repository.model.MemorySnapshot;
import com.linmu.so_backend.repository.model.Message;
import com.linmu.so_backend.repository.model.Turn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 记忆系统业务服务
 *
 * <p>在 {@link MemoryRepository} 之上提供业务封装：
 * <ul>
 *   <li>自动计算 turn.depth 与 branch_index</li>
 *   <li>加载会话历史时按树形顺序回放</li>
 *   <li>新建分支时复用父节点消息</li>
 * </ul>
 */
@Service
public class MemoryService {

    private static final Logger log = LoggerFactory.getLogger(MemoryService.class);

    private final MemoryRepository memoryRepository;

    @Autowired
    public MemoryService(MemoryRepository memoryRepository) {
        this.memoryRepository = memoryRepository;
    }

    // ============================================================
    // ==================== 会话管理 ==============================
    // ============================================================

    /**
     * 创建新会话
     *
     * @param title   会话标题
     * @param ownerId 所属用户
     * @return 新会话 id
     */
    public int createConversation(String title, String ownerId) {
        Conversation conversation = new Conversation()
                .setTitle(title)
                .setOwnerId(ownerId);
        int id = memoryRepository.saveConversation(conversation);
        log.info("创建会话: id={}, title={}", id, title);
        return id;
    }

    /**
     * 获取会话详情
     */
    public Conversation getConversation(Integer conversationId) {
        return memoryRepository.getConversationById(conversationId);
    }

    /**
     * 列出最近会话（按 updated_at 倒序）
     *
     * @param page    页码（从 1 开始）
     * @param size    每页大小
     * @param ownerId 按用户过滤（可选）
     */
    public List<Conversation> listConversations(int page, int size, String ownerId) {
        if (page < 1) page = 1;
        if (size < 1) size = 20;
        if (size > 100) size = 100;
        int offset = (page - 1) * size;
        return memoryRepository.listConversations(offset, size, ownerId);
    }

    /**
     * 重命名会话
     */
    public void renameConversation(Integer conversationId, String newTitle) {
        Conversation conv = memoryRepository.getConversationById(conversationId);
        if (conv == null) {
            throw new IllegalArgumentException("会话不存在: id=" + conversationId);
        }
        memoryRepository.updateConversationTitle(conversationId, newTitle);
    }

    /**
     * 删除会话（级联删除 turns/messages/snapshots）
     */
    public void deleteConversation(Integer conversationId) {
        Conversation conv = memoryRepository.getConversationById(conversationId);
        if (conv == null) {
            throw new IllegalArgumentException("会话不存在: id=" + conversationId);
        }
        memoryRepository.deleteConversation(conversationId);
        log.info("删除会话: id={}", conversationId);
    }

    // ============================================================
    // ==================== Turn 管理 =============================
    // ============================================================

    /**
     * 在指定父节点下添加新 turn
     *
     * <p>自动计算 branch_index（max + 1）与 depth（父节点 + 1）。
     *
     * @param conversationId 所属会话
     * @param parentTurnId   父 turn id（null 表示根 turn）
     * @param summary        轮次摘要
     * @return 新 turn id
     */
    public int addTurn(Integer conversationId, Integer parentTurnId, String summary) {
        // 计算 depth
        int depth = 0;
        if (parentTurnId != null) {
            Turn parent = memoryRepository.getTurnById(parentTurnId);
            if (parent == null) {
                throw new IllegalArgumentException("父 turn 不存在: id=" + parentTurnId);
            }
            depth = parent.getDepth() + 1;
        }

        // 计算 branch_index
        int branchIndex = memoryRepository.getMaxBranchIndex(conversationId, parentTurnId) + 1;

        Turn turn = new Turn()
                .setConversationId(conversationId)
                .setParentTurnId(parentTurnId)
                .setBranchIndex(branchIndex)
                .setDepth(depth)
                .setSummary(summary);

        int turnId = memoryRepository.saveTurn(turn);
        log.info("添加 turn: id={}, convId={}, parent={}, branch={}, depth={}",
                turnId, conversationId, parentTurnId, branchIndex, depth);
        return turnId;
    }

    /**
     * 在会话末尾追加 turn（基于 current_leaf_turn_id）
     */
    public int appendTurn(Integer conversationId, String summary) {
        Conversation conv = memoryRepository.getConversationById(conversationId);
        if (conv == null) {
            throw new IllegalArgumentException("会话不存在: id=" + conversationId);
        }
        return addTurn(conversationId, conv.getCurrentLeafTurnId(), summary);
    }

    /**
     * 获取 turn 详情
     */
    public Turn getTurn(Integer turnId) {
        return memoryRepository.getTurnById(turnId);
    }

    /**
     * 列出会话的所有 turn
     */
    public List<Turn> listTurns(Integer conversationId) {
        return memoryRepository.listTurnsByConversation(conversationId);
    }

    /**
     * 列出某 turn 的所有分支（兄弟节点）
     */
    public List<Turn> listBranches(Integer conversationId, Integer parentTurnId) {
        return memoryRepository.listChildrenTurns(conversationId, parentTurnId);
    }

    /**
     * 删除 turn
     */
    public void deleteTurn(Integer turnId) {
        memoryRepository.deleteTurn(turnId);
    }

    // ============================================================
    // ==================== Message 管理 ===========================
    // ============================================================

    /**
     * 在 turn 内追加消息
     *
     * @param turnId        所属 turn
     * @param role          user/assistant/tool/system
     * @param content       文本内容
     * @param toolCallId    工具调用 id（tool 角色必填）
     * @param toolName      工具名（assistant 调用工具时）
     * @param modelName     使用的模型
     * @param toolCallsJson 助手消息的工具调用列表 JSON（仅 assistant 角色使用）
     * @return 新消息 id
     */
    public int addMessage(Integer turnId, String role, String content,
                          String toolCallId, String toolName, String modelName,
                          String toolCallsJson) {
        return addMessage(turnId, role, content, toolCallId, toolName, modelName,
                toolCallsJson, null);
    }

    /**
     * 在 turn 内追加消息（完整参数，含思维链内容）
     *
     * @param turnId            所属 turn id
     * @param role              消息角色
     * @param content           消息内容
     * @param toolCallId        工具调用 id（tool 角色必填）
     * @param toolName          工具名（assistant 调用工具时）
     * @param modelName         使用的模型
     * @param toolCallsJson     助手消息的工具调用列表 JSON（仅 assistant 角色使用）
     * @param reasoningContent  思维链内容（思考模式专用，仅 assistant 角色使用）
     * @return 新消息 id
     */
    public int addMessage(Integer turnId, String role, String content,
                          String toolCallId, String toolName, String modelName,
                          String toolCallsJson, String reasoningContent) {
        // 校验
        if (role == null) {
            throw new IllegalArgumentException("role 不能为空");
        }
        if ("tool".equals(role) && (toolCallId == null || toolCallId.isEmpty())) {
            throw new IllegalArgumentException("tool 角色必须指定 toolCallId");
        }
        if (!"tool".equals(role) && toolCallId != null) {
            throw new IllegalArgumentException("非 tool 角色不能指定 toolCallId");
        }

        // 计算 turn_sequence
        List<Message> existing = memoryRepository.listMessagesByTurn(turnId);
        int sequence = existing.size();

        Message message = new Message()
                .setTurnId(turnId)
                .setRole(role)
                .setContent(content)
                .setToolCallId(toolCallId)
                .setToolName(toolName)
                .setModelName(modelName)
                .setToolCallsJson(toolCallsJson)
                .setReasoningContent(reasoningContent)
                .setTurnSequence(sequence);

        int id = memoryRepository.saveMessage(message);
        log.info("添加消息: id={}, turnId={}, role={}, seq={}", id, turnId, role, sequence);
        return id;
    }

    /**
     * 在 turn 内追加消息（兼容旧接口，不传 toolCallsJson）
     */
    public int addMessage(Integer turnId, String role, String content,
                          String toolCallId, String toolName, String modelName) {
        return addMessage(turnId, role, content, toolCallId, toolName, modelName, null);
    }

    /**
     * 便捷方法：添加 user 消息
     */
    public int addUserMessage(Integer turnId, String content) {
        return addMessage(turnId, "user", content, null, null, null);
    }

    /**
     * 便捷方法：添加 assistant 消息
     */
    public int addAssistantMessage(Integer turnId, String content, String modelName) {
        return addMessage(turnId, "assistant", content, null, null, modelName);
    }

    /**
     * 便捷方法：添加 tool 响应
     */
    public int addToolMessage(Integer turnId, String toolCallId, String content) {
        return addMessage(turnId, "tool", content, toolCallId, null, null);
    }

    /**
     * 加载 turn 的所有消息
     */
    public List<Message> getTurnMessages(Integer turnId) {
        return memoryRepository.listMessagesByTurn(turnId);
    }

    /**
     * 加载完整对话历史（按时间顺序）
     */
    public List<Message> getConversationHistory(Integer conversationId) {
        return memoryRepository.listMessagesByConversation(conversationId);
    }

    /**
     * 加载指定 turn 祖先链上的消息历史
     *
     * <p>从根节点到指定 turn，只包含该分支上的消息。
     * 用于从某个历史 turn 继续对话时，只加载该分支的上下文。
     *
     * @param conversationId 会话 ID
     * @param turnId         目标 turn ID
     * @return 祖先链上的消息列表（按时间顺序）
     */
    public List<Message> getAncestorChainMessages(Integer conversationId, Integer turnId) {
        return memoryRepository.listAncestorChainMessages(conversationId, turnId);
    }

    // ============================================================
    // ==================== 快照管理 ===============================
    // ============================================================

    /**
     * 创建记忆快照
     *
     * @param conversationId      所属会话
     * @param upToTurnId          压缩到此 turn
     * @param snapshotContent     摘要内容
     * @param originalTokens      原始 token 数
     * @param compressedTokens    压缩后 token 数
     * @param compressionModel    压缩所用模型
     * @return 新快照 id
     */
    public int saveSnapshot(Integer conversationId, Integer upToTurnId,
                            String snapshotContent, Integer originalTokens,
                            Integer compressedTokens, String compressionModel) {
        MemorySnapshot snapshot = new MemorySnapshot()
                .setConversationId(conversationId)
                .setUpToTurnId(upToTurnId)
                .setSnapshotContent(snapshotContent)
                .setOriginalTokenCount(originalTokens)
                .setCompressedTokenCount(compressedTokens)
                .setCompressionModel(compressionModel);
        int id = memoryRepository.saveSnapshot(snapshot);
        log.info("创建快照: id={}, convId={}, tokens={}→{}",
                id, conversationId, originalTokens, compressedTokens);
        return id;
    }

    /**
     * 获取会话最新快照
     */
    public MemorySnapshot getLatestSnapshot(Integer conversationId) {
        return memoryRepository.getLatestSnapshot(conversationId);
    }

    /**
     * 列出所有快照
     */
    public List<MemorySnapshot> listSnapshots(Integer conversationId) {
        return memoryRepository.listSnapshotsByConversation(conversationId);
    }

    // ============================================================
    // ==================== 高级操作 ===============================
    // ============================================================

    /**
     * 加载会话的完整结构（含 turn 与 message 嵌套）
     */
    public ConversationView loadFullConversation(Integer conversationId) {
        Conversation conv = memoryRepository.getConversationById(conversationId);
        if (conv == null) return null;

        List<Turn> turns = memoryRepository.listTurnsByConversation(conversationId);
        List<ConversationView.TurnView> turnViews = new ArrayList<>(turns.size());
        for (Turn turn : turns) {
            List<Message> messages = memoryRepository.listMessagesByTurn(turn.getId());
            turnViews.add(new ConversationView.TurnView(turn, messages));
        }

        List<MemorySnapshot> snapshots = memoryRepository.listSnapshotsByConversation(conversationId);
        return new ConversationView(conv, turnViews, snapshots);
    }

    /**
     * 会话完整视图（含 turn 与 message 嵌套）
     */
    @lombok.Data
    @lombok.AllArgsConstructor
    public static class ConversationView {
        private Conversation conversation;
        private List<TurnView> turns;
        private List<MemorySnapshot> snapshots;

        @lombok.Data
        @lombok.AllArgsConstructor
        public static class TurnView {
            private Turn turn;
            private List<Message> messages;
        }
    }

    // ============================================================
    // ==================== 兼容性辅助 =============================
    // ============================================================

    /**
     * 防御性空集合（占位，避免 import 警告）
     */
    @SuppressWarnings("unused")
    private <T> List<T> empty() {
        return Collections.emptyList();
    }
}
