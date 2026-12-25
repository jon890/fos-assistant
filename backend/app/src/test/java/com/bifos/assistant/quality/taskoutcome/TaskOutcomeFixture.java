package com.bifos.assistant.quality.taskoutcome;

import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 구매 일 판정 테스트가 실행 줄, 승인 줄, 카드를 SQL 로 만든다. 번호는 다른 테스트와 겹치지 않는 구간을 쓴다.
 */
final class TaskOutcomeFixture {

    static final String CONNECTOR = "outcome-shop";
    static final String PREPARE_TOOL = "mcp__outcome-shop__prepare_checkout";
    private static final AtomicLong NEXT = new AtomicLong(98_700_000L + (System.nanoTime() % 1000) * 1000);

    private final JdbcTemplate jdbc;


    TaskOutcomeFixture(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }


    long next() {
        return NEXT.incrementAndGet();
    }


    long user(boolean evaluation) {
        long id = next();
        jdbc.update("insert into app_user(id,email,display_name,group_id,role,created_at) values (?,?,?,1,'MEMBER',CURRENT_TIMESTAMP)",
            id, "outcome-" + id + "@example.test", "판정 " + id);
        if (evaluation) {
            jdbc.update("update app_user set evaluation = true where id = ?", id);
        }
        return id;
    }


    /** 루트 turn 하나다. {@code question} 이 참이면 사람이 보낸 질문이 있는 turn 이다. */
    long turn(long userId, long conversationId, Instant startedAt, boolean question, long input, long output) {
        return execution(userId, conversationId, null, startedAt, question, false, input, output, null);
    }


    long execution(
        long userId, Long conversationId, Long rootId, Instant startedAt, boolean question, boolean unattended, long input, long output,
        Long subtaskId) {
        long id = next();
        jdbc.update("""
            insert into agent_execution (id, user_id, conversation_id, root_execution_id, parent_execution_id, profile_name, cost_mode, status,
                started_at, finished_at, event_observation, input_tokens, output_tokens, question_message_id, unattended, subtask_id, latency_ms)
            values (?, ?, ?, ?, ?, 'outcome-test', 'SUBSCRIPTION', 'SUCCEEDED', ?, ?, 'OBSERVED', ?, ?, ?, ?, ?, 0)
            """, id, userId, conversationId, rootId, rootId, ts(startedAt), ts(startedAt.plusSeconds(30)), input, output,
            question ? next() : null, unattended, subtaskId);
        return id;
    }


    /** 그 실행이 맡긴 하위 작업 하나와 그 하위 작업 실행을 만들고 실행 번호를 돌려준다. */
    long subtaskExecution(long userId, long conversationId, long originExecutionId, Instant at, long input, long output) {
        long subtask = next();
        jdbc.update("""
            insert into delegated_subtask (id, work_id, seq, create_key, user_id, conversation_id, origin_execution_id, agent_id, name_text,
                task_text, depends_on, status, queued_at, runtime_session_id, correlation_session_id, created_at, updated_at)
            values (?, ?, 0, ?, ?, ?, ?, 1, '이름', '지시', '[]', 'SUCCEEDED', ?, ?, ?, ?, ?)
            """, subtask, subtask, "outcome-" + subtask, userId, conversationId, originExecutionId, ts(at), "fos-" + subtask,
            "fos-" + subtask, ts(at), ts(at));
        return execution(userId, conversationId, null, at, false, false, input, output, subtask);
    }


    void childLedger(long executionId, long input, long output) {
        Instant now = Instant.now();
        jdbc.update("""
            insert into subagent_usage_job (execution_id, child_session_id, profile_name, api_base_url, status, created_at, next_attempt_at,
                expires_at, attempts, backoff_attempts, input_tokens, cache_read_tokens, output_tokens)
            values (?, ?, 'outcome-test', 'https://hermes.example.com', 'DONE', ?, ?, ?, 0, 0, ?, 0, ?)
            """, executionId, "child-" + next(), ts(now), ts(now), ts(now), input, output);
    }


    void failedTool(long executionId, String tool) {
        jdbc.update("""
            insert into execution_event (execution_id, sequence, event_type, tool_name, failed, occurred_at)
            values (?, 1, 'TOOL_COMPLETED', ?, true, CURRENT_TIMESTAMP)
            """, executionId, tool);
    }


    /** 그 실행이 부른 플러그인 읽기 도구의 판정 줄이다. */
    long call(long userId, long conversationId, long originExecutionId, Instant at) {
        return action(userId, conversationId, originExecutionId, at, PREPARE_TOOL, "READ", "ALLOWED", null);
    }


    /** 위험도 {@code PURCHASE} 승인 줄이다. 넘기기 칸은 {@link #handoff} 로 적는다. */
    long purchase(long userId, long conversationId, long originExecutionId, Instant at, String status) {
        long id = action(userId, conversationId, originExecutionId, at, "mcp__outcome-shop__fill_checkout", "PURCHASE", "NEEDS_APPROVAL",
            status);
        jdbc.update("update connector_action set decided_at = ? where id = ?", ts(at.plusSeconds(30)), id);
        return id;
    }


    void handoff(long actionId, String need, String note, Instant closedAt, String outcome) {
        jdbc.update("""
            update connector_action set handoff_need = ?, handoff_note = ?, handoff_at = ?, handoff_closed_at = ?, handoff_outcome = ?
             where id = ?
            """, need, note, ts(closedAt == null ? Instant.now() : closedAt.minusSeconds(60)), ts(closedAt), outcome, actionId);
    }


    /** 비서가 화면 조작으로 넘긴 카드다. 승인 줄과 따로 만든 줄이고, 주문서면 결제 묶음의 첫 줄이다. */
    void screenHandoff(long userId, long conversationId, long originExecutionId, Instant at, boolean sheet, Instant closedAt, String outcome) {
        long id = action(userId, conversationId, originExecutionId, at, "browser_page_act", "WRITE", "ALLOWED", null);
        jdbc.update("""
            update connector_action set handoff_need = 'HUMAN_STEP', handoff_at = ?, handoff_closed_at = ?, handoff_outcome = ?, payment_root_id = ?
             where id = ?
            """, ts(at), ts(closedAt), outcome, sheet ? id : null, id);
    }


    void rejectedBySystem(long actionId, String reason) {
        jdbc.update("update connector_action set error_code = ? where id = ?", reason, actionId);
    }


    /** 판매처를 고른 카드다. {@code actionId} 가 null 이면 승인 줄이 아직 없다. */
    void card(long userId, long conversationId, long originExecutionId, Instant chosenAt, String url, Long actionId, String status) {
        UUID publicId = UUID.randomUUID();
        String choice = url == null ? null : "{\"url\":\"" + url + "\",\"chosen_at\":\"" + chosenAt + "\"}";
        jdbc.update("""
            insert into product_offer (public_id, user_id, conversation_id, origin_execution_id, connector_id, binding_id, dedupe_key, snapshot,
                snapshot_key_id, status, expires_at, choice, action_id, created_at)
            values (?, ?, ?, ?, ?, 1, ?, '', 1, ?, ?, ?, ?, ?)
            """, bytes(publicId), userId, conversationId, originExecutionId, CONNECTOR, "outcome-" + publicId, status,
            ts(chosenAt.plus(Duration.ofMinutes(30))), choice, actionId, ts(chosenAt.minusSeconds(60)));
    }


    String outcome(long rootId) {
        return jdbc.queryForObject("select task_outcome from agent_execution where id = ?", String.class, rootId);
    }


    private long action(long userId, long conversationId, long originExecutionId, Instant at, String tool, String risk, String decision,
        String status) {
        UUID publicId = UUID.randomUUID();
        jdbc.update("""
            insert into connector_action (public_id, user_id, connector_id, hermes_tool, risk, decision, passed, status, origin_execution_id,
                conversation_id, dedupe_key, args_sha256, created_at)
            values (?, ?, ?, ?, ?, ?, true, ?, ?, ?, ?, ?, ?)
            """, bytes(publicId), userId, CONNECTOR, tool, risk, decision, status, originExecutionId, conversationId, "outcome-" + publicId,
            "0".repeat(64), ts(at));
        return jdbc.queryForObject("select id from connector_action where dedupe_key = ?", Long.class, "outcome-" + publicId);
    }


    private static Timestamp ts(Instant at) {
        return at == null ? null : Timestamp.from(at);
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
