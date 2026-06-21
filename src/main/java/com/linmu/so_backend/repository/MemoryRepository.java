package com.linmu.so_backend.repository;

import com.linmu.so_backend.repository.model.Conversation;
import com.linmu.so_backend.repository.model.MemorySnapshot;
import com.linmu.so_backend.repository.model.Message;
import com.linmu.so_backend.repository.model.Turn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 记忆系统持久层
 *
 * <p>提供会话、turn、message、snapshot 的 CRUD。
 * 由于 DuckDB 不支持触发器，原 SQLite 中的
 * "INSERT turn → UPDATE conversation.current_leaf_turn_id"、
 * "INSERT message → UPDATE conversation.updated_at" 等逻辑
 * 在此 Repository 中通过 SQL 显式完成。
 */
@Repository
public class MemoryRepository {

    private static final Logger log = LoggerFactory.getLogger(MemoryRepository.class);

    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public MemoryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    // ============================================================
    // ==================== Conversation CRUD =====================
    // ============================================================

    /**
     * 创建新会话
     *
     * <p>如果传入的 id 已有值，会先查重避免主键冲突。
     */
    public int saveConversation(Conversation conversation) {
        String title = conversation.getTitle() == null ? null : "'" + escape(conversation.getTitle()) + "'";
        String ownerId = conversation.getOwnerId() == null ? null : "'" + escape(conversation.getOwnerId()) + "'";
        String metadata = conversation.getMetadata() == null ? null : "'" + escape(conversation.getMetadata()) + "'";

        String sql = "INSERT INTO conversations (id, current_leaf_turn_id, title, owner_id, metadata) VALUES ("
                + "nextval('conversations_seq'), "
                + (conversation.getCurrentLeafTurnId() == null ? "NULL" : conversation.getCurrentLeafTurnId()) + ", "
                + (title == null ? "NULL" : title) + ", "
                + (ownerId == null ? "NULL" : ownerId) + ", "
                + (metadata == null ? "NULL" : metadata) +
                ")";
        int id = executeInsertWithSeq(sql, "conversations_seq");
        conversation.setId(id);
        return id;
    }

    /**
     * 根据 id 查询会话
     */
    public Conversation getConversationById(Integer id) {
        if (id == null || id <= 0) return null;
        String sql = "SELECT * FROM conversations WHERE id = " + id;
        List<Conversation> list = jdbcTemplate.query(sql, conversationRowMapper());
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 查询所有会话（按更新时间倒序）
     */
    public List<Conversation> listConversations(int offset, int limit, String ownerId) {
        StringBuilder sql = new StringBuilder("SELECT * FROM conversations");
        if (ownerId != null && !ownerId.trim().isEmpty()) {
            sql.append(" WHERE owner_id = '").append(escape(ownerId.trim())).append("'");
        }
        sql.append(" ORDER BY updated_at DESC LIMIT ").append(limit)
                .append(" OFFSET ").append(offset);
        return jdbcTemplate.query(sql.toString(), conversationRowMapper());
    }

    /**
     * 统计会话数量
     */
    public int countConversations(String ownerId) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM conversations");
        if (ownerId != null && !ownerId.trim().isEmpty()) {
            sql.append(" WHERE owner_id = '").append(escape(ownerId.trim())).append("'");
        }
        Integer count = jdbcTemplate.queryForObject(sql.toString(), Integer.class);
        return count != null ? count : 0;
    }

    /**
     * 更新会话标题
     *
     * <p>使用 INSERT OR REPLACE 代替 UPDATE，绕过 DuckDB ART 索引的约束冲突问题。
     * 详见：https://duckdb.org/docs/sql/indexes#constraint-checking-in-update-statements
     */
    public void updateConversationTitle(Integer id, String title) {
        Conversation conv = getConversationById(id);
        if (conv == null) return;
        conv.setTitle(title == null ? "" : title);
        replaceConversation(conv);
    }

    /**
     * 更新 current_leaf_turn_id（应用层模拟触发器）
     *
     * <p>使用 INSERT OR REPLACE 代替 UPDATE，绕过 DuckDB ART 索引的约束冲突问题。
     */
    public void updateConversationLeaf(Integer conversationId, Integer turnId) {
        Conversation conv = getConversationById(conversationId);
        if (conv == null) return;
        conv.setCurrentLeafTurnId(turnId);
        replaceConversation(conv);
    }

    /**
     * 触碰会话的 updated_at（应用层模拟触发器）
     *
     * <p>使用 INSERT OR REPLACE 代替 UPDATE，绕过 DuckDB ART 索引的约束冲突问题。
     */
    public void touchConversation(Integer conversationId) {
        Conversation conv = getConversationById(conversationId);
        if (conv == null) return;
        replaceConversation(conv);
    }

    /**
     * 替换会话行（INSERT OR REPLACE，绕过 DuckDB UPDATE 约束冲突）
     *
     * <p>DuckDB 对有主键索引的表执行 UPDATE 时，内部会转为 DELETE + INSERT，
     * 但由于按 chunk 处理，可能误判主键冲突。即使手动在事务中 DELETE + INSERT，
     * ART 索引仍可能报 Duplicate key 错误。
     *
     * <p>解决方案：使用 DuckDB 原生的 {@code INSERT OR REPLACE INTO} 语句，
     * 这是单条 SQL 的 upsert 操作，由引擎内部正确处理索引冲突。
     *
     * @param conv 包含最新字段值的会话对象（id 不可变）
     */
    private void replaceConversation(Conversation conv) {
        String title = conv.getTitle() == null ? null : "'" + escape(conv.getTitle()) + "'";
        String ownerId = conv.getOwnerId() == null ? null : "'" + escape(conv.getOwnerId()) + "'";
        String metadata = conv.getMetadata() == null ? null : "'" + escape(conv.getMetadata()) + "'";

        /* INSERT OR REPLACE：主键冲突时替换整行，保留原 id 和 created_at，更新 updated_at */
        String sql = "INSERT OR REPLACE INTO conversations (id, current_leaf_turn_id, title, owner_id, metadata, created_at, updated_at) VALUES ("
                + conv.getId() + ", "
                + (conv.getCurrentLeafTurnId() == null ? "NULL" : conv.getCurrentLeafTurnId()) + ", "
                + (title == null ? "NULL" : title) + ", "
                + (ownerId == null ? "NULL" : ownerId) + ", "
                + (metadata == null ? "NULL" : metadata) + ", "
                + (conv.getCreatedAt() == null ? "epoch_ms(now())" : conv.getCreatedAt()) + ", "
                + "epoch_ms(now())"
                + ")";
        jdbcTemplate.execute(sql);
    }

    /**
     * 删除会话（级联删除 turns、messages、snapshots）
     *
     * <p>应用层模拟触发器：DuckDB 不支持 ON DELETE CASCADE。
     */
    public void deleteConversation(Integer id) {
        // 1. 找出所有 turn id
        List<Integer> turnIds = jdbcTemplate.query(
                "SELECT id FROM turns WHERE conversation_id = " + id,
                (rs, rowNum) -> rs.getInt("id"));

        // 2. 删除这些 turn 下的所有 messages
        if (!turnIds.isEmpty()) {
            String turnIdList = turnIds.toString().replace("[", "(").replace("]", ")");
            jdbcTemplate.execute("DELETE FROM messages WHERE turn_id IN " + turnIdList);
        }

        // 3. 删除 turns
        jdbcTemplate.execute("DELETE FROM turns WHERE conversation_id = " + id);

        // 4. 删除 snapshots
        jdbcTemplate.execute("DELETE FROM memory_snapshots WHERE conversation_id = " + id);

        // 5. 删除会话本身
        jdbcTemplate.execute("DELETE FROM conversations WHERE id = " + id);

        log.info("级联删除会话: id={}, turns={}", id, turnIds.size());
    }

    // ============================================================
    // ========================== Turn =============================
    // ============================================================

    /**
     * 创建新 turn
     *
     * <p>同时维护 conversation.current_leaf_turn_id 与 updated_at。
     */
    public int saveTurn(Turn turn) {
        String summary = turn.getSummary() == null ? null : "'" + escape(turn.getSummary()) + "'";
        String sql = "INSERT INTO turns (id, conversation_id, parent_turn_id, branch_index, depth, summary) VALUES ("
                + "nextval('turns_seq'), "
                + turn.getConversationId() + ", "
                + (turn.getParentTurnId() == null ? "NULL" : turn.getParentTurnId()) + ", "
                + turn.getBranchIndex() + ", "
                + turn.getDepth() + ", "
                + (summary == null ? "NULL" : summary) +
                ")";
        int id = executeInsertWithSeq(sql, "turns_seq");
        turn.setId(id);

        // 模拟 triggers：更新会话的叶子节点指针与 updated_at
        updateConversationLeaf(turn.getConversationId(), id);
        return id;
    }

    /**
     * 根据 id 查询 turn
     */
    public Turn getTurnById(Integer id) {
        if (id == null || id <= 0) return null;
        String sql = "SELECT * FROM turns WHERE id = " + id;
        List<Turn> list = jdbcTemplate.query(sql, turnRowMapper());
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 查询会话下的所有 turn（按深度与 branch_index 排序）
     */
    public List<Turn> listTurnsByConversation(Integer conversationId) {
        String sql = "SELECT * FROM turns WHERE conversation_id = "
                + conversationId + " ORDER BY depth, branch_index, id";
        return jdbcTemplate.query(sql, turnRowMapper());
    }

    /**
     * 查询某个父节点的所有子 turn（兄弟节点）
     *
     * @param parentTurnId 父节点 id（传 null 查询根节点）
     */
    public List<Turn> listChildrenTurns(Integer conversationId, Integer parentTurnId) {
        String where = parentTurnId == null
                ? "parent_turn_id IS NULL"
                : "parent_turn_id = " + parentTurnId;
        String sql = "SELECT * FROM turns WHERE conversation_id = "
                + conversationId + " AND " + where + " ORDER BY branch_index";
        return jdbcTemplate.query(sql, turnRowMapper());
    }

    /**
     * 计算某父节点下当前最大的 branch_index（用于新增分支时 +1）
     *
     * @return 最大值（无子节点返回 -1）
     */
    public int getMaxBranchIndex(Integer conversationId, Integer parentTurnId) {
        String where = parentTurnId == null
                ? "parent_turn_id IS NULL"
                : "parent_turn_id = " + parentTurnId;
        String sql = "SELECT COALESCE(MAX(branch_index), -1) FROM turns "
                + "WHERE conversation_id = " + conversationId + " AND " + where;
        Integer max = jdbcTemplate.queryForObject(sql, Integer.class);
        return max == null ? -1 : max;
    }

    /**
     * 删除 turn（级联删除其 messages）
     */
    public void deleteTurn(Integer id) {
        // 1. 找出 conversation_id（用于更新叶子指针）
        Turn turn = getTurnById(id);
        if (turn == null) return;

        // 2. 删除 messages
        jdbcTemplate.execute("DELETE FROM messages WHERE turn_id = " + id);

        // 3. 删除 turn
        jdbcTemplate.execute("DELETE FROM turns WHERE id = " + id);

        // 4. 如果删除的是叶子，回退到父节点
        Conversation conv = getConversationById(turn.getConversationId());
        if (conv != null && id.equals(conv.getCurrentLeafTurnId())) {
            updateConversationLeaf(turn.getConversationId(), turn.getParentTurnId());
        }
    }

    // ============================================================
    // ========================== Message ==========================
    // ============================================================

    /**
     * 创建新 message
     *
     * <p>同时触碰会话的 updated_at。
     */
    public int saveMessage(Message message) {
        String content = message.getContent() == null ? null : "'" + escape(message.getContent()) + "'";
        String reasoning = message.getReasoningContent() == null ? null : "'" + escape(message.getReasoningContent()) + "'";
        String toolName = message.getToolName() == null ? null : "'" + escape(message.getToolName()) + "'";
        String toolCallId = message.getToolCallId() == null ? null : "'" + escape(message.getToolCallId()) + "'";
        String toolCallsJson = message.getToolCallsJson() == null ? null : "'" + escape(message.getToolCallsJson()) + "'";
        String modelName = message.getModelName() == null ? null : "'" + escape(message.getModelName()) + "'";

        String sql = "INSERT INTO messages (id, turn_id, role, content, reasoning_content, "
                + "tool_name, tool_call_id, tool_calls_json, turn_sequence, prompt_tokens, completion_tokens, model_name) "
                + "VALUES (nextval('messages_seq'), "
                + message.getTurnId() + ", "
                + "'" + escape(message.getRole()) + "', "
                + (content == null ? "NULL" : content) + ", "
                + (reasoning == null ? "NULL" : reasoning) + ", "
                + (toolName == null ? "NULL" : toolName) + ", "
                + (toolCallId == null ? "NULL" : toolCallId) + ", "
                + (toolCallsJson == null ? "NULL" : toolCallsJson) + ", "
                + message.getTurnSequence() + ", "
                + (message.getPromptTokens() == null ? "NULL" : message.getPromptTokens()) + ", "
                + (message.getCompletionTokens() == null ? "NULL" : message.getCompletionTokens()) + ", "
                + (modelName == null ? "NULL" : modelName) +
                ")";
        int id = executeInsertWithSeq(sql, "messages_seq");
        message.setId(id);

        // 模拟触发器：触碰会话的 updated_at
        Turn turn = getTurnById(message.getTurnId());
        if (turn != null) {
            touchConversation(turn.getConversationId());
        }
        return id;
    }

    /**
     * 查询 turn 下的所有消息（按 turn_sequence 排序）
     */
    public List<Message> listMessagesByTurn(Integer turnId) {
        String sql = "SELECT * FROM messages WHERE turn_id = " + turnId
                + " ORDER BY turn_sequence";
        return jdbcTemplate.query(sql, messageRowMapper());
    }

    /**
     * 查询会话下所有消息（按 turn.depth, message.turn_sequence 排序）
     *
     * <p>用于加载完整对话历史。
     */
    public List<Message> listMessagesByConversation(Integer conversationId) {
        String sql = "SELECT m.* FROM messages m "
                + "INNER JOIN turns t ON m.turn_id = t.id "
                + "WHERE t.conversation_id = " + conversationId
                + " ORDER BY t.depth, t.branch_index, m.turn_sequence";
        return jdbcTemplate.query(sql, messageRowMapper());
    }

    /**
     * 查询指定 turn 的祖先链上的所有消息
     *
     * <p>使用递归 CTE 从目标 turn 向上追溯到根节点，
     * 然后查询这些 turn 下的所有消息，按 depth 和 turn_sequence 排序。
     *
     * <p>使用场景：从会话的某个历史 turn 继续对话时，
     * 只需要加载该分支上的消息历史，而非所有分支的消息。
     *
     * @param conversationId 会话 ID（用于约束递归范围）
     * @param turnId         目标 turn ID
     * @return 祖先链上的消息列表（按时间顺序）
     */
    public List<Message> listAncestorChainMessages(Integer conversationId, Integer turnId) {
        String sql = "WITH RECURSIVE ancestor_chain AS ("
                + "  SELECT * FROM turns WHERE id = " + turnId
                + "                    AND conversation_id = " + conversationId
                + "  UNION ALL"
                + "  SELECT t.* FROM turns t"
                + "  INNER JOIN ancestor_chain a ON t.id = a.parent_turn_id"
                + ")"
                + " SELECT m.* FROM messages m"
                + " INNER JOIN ancestor_chain a ON m.turn_id = a.id"
                + " ORDER BY a.depth, m.turn_sequence";
        return jdbcTemplate.query(sql, messageRowMapper());
    }

    /**
     * 根据 tool_call_id 反查（tool 响应→对应 assistant 调用）
     */
    public Message getMessageByToolCallId(String toolCallId) {
        if (toolCallId == null || toolCallId.isEmpty()) return null;
        String sql = "SELECT * FROM messages WHERE tool_call_id = '"
                + escape(toolCallId) + "' LIMIT 1";
        List<Message> list = jdbcTemplate.query(sql, messageRowMapper());
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 删除消息
     */
    public void deleteMessage(Integer id) {
        jdbcTemplate.execute("DELETE FROM messages WHERE id = " + id);
    }

    // ============================================================
    // ====================== Memory Snapshot =====================
    // ============================================================

    /**
     * 创建新快照
     */
    public int saveSnapshot(MemorySnapshot snapshot) {
        String sql = "INSERT INTO memory_snapshots (id, conversation_id, up_to_turn_id, "
                + "snapshot_content, original_token_count, compressed_token_count, compression_model) "
                + "VALUES (nextval('memory_snapshots_seq'), "
                + snapshot.getConversationId() + ", "
                + (snapshot.getUpToTurnId() == null ? "NULL" : snapshot.getUpToTurnId()) + ", "
                + "'" + escape(snapshot.getSnapshotContent()) + "', "
                + (snapshot.getOriginalTokenCount() == null ? "NULL" : snapshot.getOriginalTokenCount()) + ", "
                + (snapshot.getCompressedTokenCount() == null ? "NULL" : snapshot.getCompressedTokenCount()) + ", "
                + (snapshot.getCompressionModel() == null ? "NULL" : "'" + escape(snapshot.getCompressionModel()) + "'") +
                ")";
        int id = executeInsertWithSeq(sql, "memory_snapshots_seq");
        snapshot.setId(id);
        return id;
    }

    /**
     * 查询会话下的所有快照（按创建时间倒序）
     */
    public List<MemorySnapshot> listSnapshotsByConversation(Integer conversationId) {
        String sql = "SELECT * FROM memory_snapshots WHERE conversation_id = "
                + conversationId + " ORDER BY created_at DESC";
        return jdbcTemplate.query(sql, snapshotRowMapper());
    }

    /**
     * 获取会话最新的一条快照
     */
    public MemorySnapshot getLatestSnapshot(Integer conversationId) {
        String sql = "SELECT * FROM memory_snapshots WHERE conversation_id = "
                + conversationId + " ORDER BY created_at DESC LIMIT 1";
        List<MemorySnapshot> list = jdbcTemplate.query(sql, snapshotRowMapper());
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 删除快照
     */
    public void deleteSnapshot(Integer id) {
        jdbcTemplate.execute("DELETE FROM memory_snapshots WHERE id = " + id);
    }

    // ============================================================
    // ====================== 私有辅助方法 =========================
    // ============================================================

    /**
     * 转义 SQL 字符串中的单引号
     */
    private String escape(String s) {
        if (s == null) return null;
        return s.replace("'", "''");
    }

    /**
     * 执行 INSERT 并返回自增 ID
     */
    private int executeInsertWithSeq(String sql, String seqName) {
        jdbcTemplate.execute(sql);
        Integer id = jdbcTemplate.queryForObject(
                "SELECT currval('" + seqName + "')", Integer.class);
        return id == null ? 0 : id;
    }

    private RowMapper<Conversation> conversationRowMapper() {
        return (rs, rowNum) -> new Conversation()
                .setId(rs.getInt("id"))
                .setCurrentLeafTurnId((Integer) rs.getObject("current_leaf_turn_id"))
                .setTitle(rs.getString("title"))
                .setOwnerId(rs.getString("owner_id"))
                .setMetadata(rs.getString("metadata"))
                .setCreatedAt((Long) rs.getObject("created_at"))
                .setUpdatedAt((Long) rs.getObject("updated_at"));
    }

    private RowMapper<Turn> turnRowMapper() {
        return (rs, rowNum) -> new Turn()
                .setId(rs.getInt("id"))
                .setConversationId(rs.getInt("conversation_id"))
                .setParentTurnId((Integer) rs.getObject("parent_turn_id"))
                .setBranchIndex(rs.getInt("branch_index"))
                .setDepth(rs.getInt("depth"))
                .setSummary(rs.getString("summary"))
                .setCreatedAt((Long) rs.getObject("created_at"));
    }

    private RowMapper<Message> messageRowMapper() {
        return (rs, rowNum) -> new Message()
                .setId(rs.getInt("id"))
                .setTurnId(rs.getInt("turn_id"))
                .setRole(rs.getString("role"))
                .setContent(rs.getString("content"))
                .setReasoningContent(rs.getString("reasoning_content"))
                .setToolName(rs.getString("tool_name"))
                .setToolCallId(rs.getString("tool_call_id"))
                .setToolCallsJson(rs.getString("tool_calls_json"))
                .setTurnSequence(rs.getInt("turn_sequence"))
                .setPromptTokens((Integer) rs.getObject("prompt_tokens"))
                .setCompletionTokens((Integer) rs.getObject("completion_tokens"))
                .setModelName(rs.getString("model_name"))
                .setCreatedAt((Long) rs.getObject("created_at"));
    }

    private RowMapper<MemorySnapshot> snapshotRowMapper() {
        return (rs, rowNum) -> new MemorySnapshot()
                .setId(rs.getInt("id"))
                .setConversationId(rs.getInt("conversation_id"))
                .setUpToTurnId((Integer) rs.getObject("up_to_turn_id"))
                .setSnapshotContent(rs.getString("snapshot_content"))
                .setOriginalTokenCount((Integer) rs.getObject("original_token_count"))
                .setCompressedTokenCount((Integer) rs.getObject("compressed_token_count"))
                .setCompressionModel(rs.getString("compression_model"))
                .setCreatedAt((Long) rs.getObject("created_at"));
    }

    // ============================================================
    // ====================== 兼容性占位方法 =======================
    // ============================================================

    /**
     * 防御性兜底：避免有人误导入 List
     */
    @SuppressWarnings("unused")
    private List<Integer> emptyIds() {
        return Collections.emptyList();
    }

    @SuppressWarnings("unused")
    private List<String> emptyStrings() {
        return new ArrayList<>();
    }
}
