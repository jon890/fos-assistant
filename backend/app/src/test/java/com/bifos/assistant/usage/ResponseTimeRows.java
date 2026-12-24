package com.bifos.assistant.usage;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 응답 시간 테스트가 실행 줄과 결과 쪽 줄(맡긴 실행, 하위 에이전트 등록, 하위 작업, 전달 묶음, 도구 사건)을 표에 바로 넣는 도구다.
 *
 * <p>대화 흐름을 거치지 않고 결과 쪽 상태 조합을 만들려고 SQL 로 넣는다. 한 테스트의 줄은 {@code profile} 로 묶어 지운다.
 */
final class ResponseTimeRows {

    static final Long AGENT_ID = 1L;

    private final JdbcTemplate jdbc;
    private final String profile;


    ResponseTimeRows(JdbcTemplate jdbc, String profile) {
        this.jdbc = jdbc;
        this.profile = profile;
    }


    void clear() {
        jdbc.update("DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE profile_name = ?)", profile);
        jdbc.update("DELETE FROM hermes_session_binding WHERE profile_name = ?", profile);
        jdbc.update("DELETE FROM delegated_subtask WHERE runtime_session_id = ?", profile);
        jdbc.update("DELETE FROM result_delivery WHERE last_attempt_error_code = ?", profile);
        jdbc.update("DELETE FROM agent_execution WHERE profile_name = ?", profile);
    }


    /** 측정을 연 루트 실행이다. {@code status} 가 {@code SUCCEEDED} 면 답 저장 시각을 끝난 시각으로 둔다. */
    Long root(Long userId, Long conversationId, String scope, String status, String tier, Instant startedAt, Instant finishedAt) {
        jdbc.update("""
                INSERT INTO agent_execution (user_id, conversation_id, agent_id, profile_name, runtime, cost_mode, status, event_observation,
                    model_tier, started_at, finished_at, response_scope, response_time_version, response_started_at, response_answered_at)
                VALUES (?, ?, ?, ?, 'HERMES', 'SUBSCRIPTION', ?, 'UNKNOWN', ?, ?, ?, ?, 1, ?, ?)
                """, userId, conversationId, AGENT_ID, profile, status, tier, ts(startedAt), ts(finishedAt), scope, ts(startedAt),
            "SUCCEEDED".equals(status) ? ts(finishedAt) : null);
        return lastId();
    }


    /** 루트가 바로 맡긴 실행이다. */
    Long delegatedChild(Long userId, Long parentId, String status, Instant finishedAt) {
        jdbc.update("""
                INSERT INTO agent_execution (user_id, agent_id, profile_name, runtime, cost_mode, status, event_observation,
                    parent_execution_id, root_execution_id, delegation_key, started_at, finished_at)
                VALUES (?, ?, ?, 'HERMES', 'SUBSCRIPTION', ?, 'UNKNOWN', ?, ?, ?, ?, ?)
                """, userId, AGENT_ID, profile, status, parentId, parentId, UUID.randomUUID().toString().replace("-", ""),
            ts(finishedAt.minusSeconds(5)), ts(finishedAt));
        return lastId();
    }


    void markDelivered(Long executionId, Instant at, Long receivedBy) {
        jdbc.update("UPDATE agent_execution SET result_delivered_at = ?, result_received_by_execution_id = ? WHERE id = ?",
            ts(at), receivedBy, executionId);
    }


    /** 루트에서 시작해 끝 소식으로 대화를 깨울 Hermes 하위 에이전트다. */
    Long nativeChild(Long userId, Long originId) {
        jdbc.update("""
                INSERT INTO hermes_session_binding (profile_name, session_id, user_id, origin_execution_id, root_session_id,
                    parent_session_id, wake_eligible, created_at)
                VALUES (?, ?, ?, ?, 'fos-root', 'fos-root', true, ?)
                """, profile, "child-" + UUID.randomUUID(), userId, originId, ts(Instant.now()));
        return jdbc.queryForObject("SELECT MAX(id) FROM hermes_session_binding WHERE profile_name = ?", Long.class, profile);
    }


    /** 루트가 만든 일의 하위 작업 하나다. 일 번호는 줄 번호와 같게 둔다. 실행 줄은 따로 만든다. */
    Long work(Long userId, Long conversationId, Long originId) {
        jdbc.update("""
                INSERT INTO delegated_subtask (work_id, seq, create_key, user_id, conversation_id, origin_execution_id, agent_id, name_text,
                    task_text, depends_on, status, queued_at, runtime_session_id, correlation_session_id, continue_dependents, updated_at, created_at)
                VALUES (0, 1, ?, ?, ?, ?, ?, '이름', '할 일', '[]', 'WAITING', ?, ?, ?, false, ?, ?)
                """, UUID.randomUUID().toString(), userId, conversationId, originId, AGENT_ID, ts(Instant.now()), profile, profile,
            ts(Instant.now()), ts(Instant.now()));
        Long id = jdbc.queryForObject("SELECT MAX(id) FROM delegated_subtask WHERE runtime_session_id = ?", Long.class, profile);
        jdbc.update("UPDATE delegated_subtask SET work_id = ? WHERE id = ?", id, id);
        return id;
    }


    /** 그 일의 하위 작업 실행 줄이다. 루트 turn 이 끝난 뒤에 생길 수 있다. */
    Long workExecution(Long userId, Long subtaskId, Long parentId, Instant finishedAt) {
        Long id = delegatedChild(userId, parentId, "SUCCEEDED", finishedAt);
        jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", subtaskId, id);
        return id;
    }


    /** 대화의 결과 전달 묶음이다. 항목 하나와 마지막 시도의 상태를 둔다. */
    void delivery(Long conversationId, String source, Long resultKey, String attemptStatus, Instant finishedAt) {
        jdbc.update("""
                INSERT INTO result_delivery (conversation_id, status, attempt_count, updated_at, items_json, last_attempt_status,
                    last_attempt_started_at, last_attempt_finished_at, last_attempt_error_code, created_at)
                VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?)
                """, conversationId, switch (attemptStatus) {
            case "RUNNING" -> "DELIVERING";
            case "SUCCEEDED" -> "DELIVERED";
            default -> attemptStatus;
        }, ts(Instant.now()),
            "{\"version\":1,\"items\":[{\"source\":\"" + source + "\",\"resultKey\":\"" + resultKey + "\"}]}", attemptStatus,
            ts(finishedAt == null ? Instant.now() : finishedAt.minusSeconds(3)), ts(finishedAt), profile, ts(Instant.now()));
    }


    /** 실행의 도구 사건 줄이다. */
    void tool(Long executionId, String type, String toolName, String calledToolName, String errorType, String callId) {
        Integer next = jdbc.queryForObject("SELECT COALESCE(MAX(sequence), 0) + 1 FROM execution_event WHERE execution_id = ?",
            Integer.class, executionId);
        jdbc.update("""
                INSERT INTO execution_event (execution_id, sequence, event_type, occurred_at, tool_name, called_tool_name, error_type,
                    tool_call_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, executionId, next, type, ts(Instant.now()), toolName, calledToolName, errorType, callId);
    }


    /** 걸린 시간이 있는 끝난 도구 줄이다. {@code durationMs} 가 null 이면 시간을 모르는 호출이다. */
    void toolTime(Long executionId, Long durationMs, String errorType) {
        tool(executionId, "TOOL_COMPLETED", "terminal", null, errorType, null);
        Integer sequence = jdbc.queryForObject("SELECT MAX(sequence) FROM execution_event WHERE execution_id = ?", Integer.class, executionId);
        jdbc.update("UPDATE execution_event SET duration_ms = ? WHERE execution_id = ? AND sequence = ?", durationMs, executionId, sequence);
    }


    /** 이미 적은 왕복 줄에 추론, 캐시 쓰기 토큰과 도구 설명 읽기 수를 적는다. */
    void extras(Long executionId, int sequence, String json) {
        jdbc.update("UPDATE execution_event SET detail = ? WHERE execution_id = ? AND sequence = ?", json, executionId, -sequence);
    }


    /** 이미 묶음에 넣은 사람이 보낸 turn 이다. 시각은 시작부터의 초로 준다. 빈 시각은 음수로 준다. */
    Long settled(Long userId, String kind, String tier, int seqAll, Integer seqTier, Instant startedAt, long displaySeconds,
        long answerSeconds, long doneSeconds, String outcome, String prepJson) {
        Long id = root(userId, 9_100L, "CHAT", "SUCCEEDED".equals(outcome) ? "SUCCEEDED" : outcome, tier, startedAt,
            startedAt.plusSeconds(doneSeconds));
        jdbc.update("""
                UPDATE agent_execution SET response_kind = ?, response_seq_all = ?, response_seq_tier = ?, response_first_display_at = ?,
                    response_first_answer_at = ?, response_done_at = ?, response_outcome = ?, response_prep_json = ?
                 WHERE id = ?
                """, kind, seqAll, seqTier, ts(displaySeconds < 0 ? null : startedAt.plusSeconds(displaySeconds)),
            ts(answerSeconds < 0 ? null : startedAt.plusSeconds(answerSeconds)), ts(startedAt.plusSeconds(doneSeconds)), outcome, prepJson, id);
        return id;
    }


    /** 그 실행의 루트 session 모델 왕복 하나다. 순번은 1 부터, 사건 번호는 0 아래로 내려간다. */
    void modelCall(Long executionId, int sequence, long durationMs, Long inputTokens, Long cacheReadTokens, Instant receivedAt) {
        jdbc.update("""
                INSERT INTO execution_event (execution_id, sequence, event_type, occurred_at, hermes_session_id, model_turn_key,
                    model_request_key, model_call_sequence, duration_ms, input_tokens, output_tokens, cache_read_tokens, model_child_session,
                    received_at)
                VALUES (?, ?, 'MODEL_CALL', ?, 'fos-root', 'turn', ?, ?, ?, ?, 10, ?, false, ?)
                """, executionId, -sequence, ts(receivedAt), "request-" + sequence, sequence, durationMs, inputTokens, cacheReadTokens,
            ts(receivedAt));
    }


    /** 고른 session 과 턴의 모델 왕복 하나다. 하위 에이전트 session 이면 {@code child} 가 참이다. 사건 번호는 -2000 아래로 내려간다. */
    void sessionCall(Long executionId, String session, boolean child, String turn, int sequence, Long cacheReadTokens, Instant receivedAt) {
        Integer next = jdbc.queryForObject("SELECT COALESCE(MIN(sequence), -2000) - 1 FROM execution_event WHERE execution_id = ? AND sequence < -1999",
            Integer.class, executionId);
        jdbc.update("""
                INSERT INTO execution_event (execution_id, sequence, event_type, occurred_at, hermes_session_id, model_turn_key,
                    model_request_key, model_call_sequence, duration_ms, input_tokens, output_tokens, cache_read_tokens, model_child_session,
                    received_at)
                VALUES (?, ?, 'MODEL_CALL', ?, ?, ?, ?, ?, 500, 100, 10, ?, ?, ?)
                """, executionId, next, ts(receivedAt), session, turn, turn + "-" + sequence, sequence, cacheReadTokens, child,
            ts(receivedAt));
    }


    /** 그 실행에 준비 내역을 적는다. */
    void prep(Long executionId, String json) {
        jdbc.update("UPDATE agent_execution SET response_prep_json = ? WHERE id = ?", json, executionId);
    }


    /** 그 실행의 루트 session 턴 종료 표식이다. */
    void turnEnd(Long executionId, int expected, Instant receivedAt) {
        jdbc.update("""
                INSERT INTO execution_event (execution_id, sequence, event_type, occurred_at, hermes_session_id, model_turn_key,
                    model_request_key, model_calls_expected, model_child_session, received_at)
                VALUES (?, ?, 'MODEL_TURN_END', ?, 'fos-root', 'turn', 'end', ?, false, ?)
                """, executionId, -1000, ts(receivedAt), expected, ts(receivedAt));
    }


    String column(Long id, String name) {
        return jdbc.queryForObject("SELECT " + name + " FROM agent_execution WHERE id = ?", String.class, id);
    }


    Integer number(Long id, String name) {
        return jdbc.queryForObject("SELECT " + name + " FROM agent_execution WHERE id = ?", Integer.class, id);
    }


    Instant instant(Long id, String name) {
        Timestamp value = jdbc.queryForObject("SELECT " + name + " FROM agent_execution WHERE id = ?", Timestamp.class, id);
        return value == null ? null : value.toInstant();
    }


    private Long lastId() {
        return jdbc.queryForObject("SELECT MAX(id) FROM agent_execution WHERE profile_name = ?", Long.class, profile);
    }


    private static Timestamp ts(Instant at) {
        return at == null ? null : Timestamp.from(at);
    }
}
