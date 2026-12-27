package com.bifos.assistant.testsupport;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 완료한 일 테스트가 원본 기록(할 일, 승인 줄, 작업 기록, 실행, 답)을 끝난 시각까지 정해 넣는 도우미다. 저장 경로를 거치지 않고 줄 모양만 맞춘다.
 *
 * <p>테스트마다 새로 만들고 끝에 {@link #cleanup()} 을 부른다. 만든 사용자의 줄만 지운다.
 */
public final class FinishedWorkFixture {
    private final JdbcTemplate jdbc;
    private final AppUserRepository users;
    private final AgentRepository agents;
    private final ConversationRepository conversations;
    private final AgentExecutionRepository executions;
    private final ChatMessageRepository messages;
    private final List<Long> created = new ArrayList<>();


    public FinishedWorkFixture(JdbcTemplate jdbc, AppUserRepository users, AgentRepository agents, ConversationRepository conversations,
        AgentExecutionRepository executions, ChatMessageRepository messages) {
        this.jdbc = jdbc;
        this.users = users;
        this.agents = agents;
        this.conversations = conversations;
        this.executions = executions;
        this.messages = messages;
    }


    public CurrentUser user() {
        String email = "finished-work-" + UUID.randomUUID() + "@example.com";
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        created.add(user.id());
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    public Agent agent(CurrentUser owner, String name) {
        String code = "finished-" + UUID.randomUUID().toString().substring(0, 8);
        return agents.save(Agent.of(code, name, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, owner.id()));
    }


    public Conversation room(CurrentUser owner, Agent agent, Instant at) {
        return conversations.save(Conversation.startedForRoom(owner.id(), "대화방", agent.id(), at));
    }


    public Conversation archive(CurrentUser owner, Agent agent, Instant at) {
        return conversations.save(Conversation.startedBy(owner.id(), "지난 대화", agent.id(), at));
    }


    public Conversation checkRun(CurrentUser owner, Agent agent, Instant at) {
        return conversations.save(Conversation.startedForCheckRun(owner.id(), "살펴보기", agent.id(), at));
    }


    /** 대화를 지운 것으로 적는다. */
    public void delete(Conversation conversation, Instant at) {
        jdbc.update("UPDATE conversation SET deleted_at = ? WHERE id = ?", Timestamp.from(at), conversation.id());
    }


    /** 사람이 있는 루트 turn 이다. {@code finishedAt} 이 null 이면 실행 중이다. */
    public AgentExecution root(CurrentUser owner, Agent agent, Conversation conversation, Instant startedAt, Instant finishedAt,
        ExecutionStatus status) {
        return save(owner, agent, conversation, null, startedAt, finishedAt, status);
    }


    /** 맡겨 만든 자식 실행이다. */
    public AgentExecution delegation(AgentExecution parent, Agent agent, Instant startedAt, Instant finishedAt, ExecutionStatus status) {
        AgentExecution.Builder builder = builder(parent.userId(), agent, parent.conversationId(), startedAt, finishedAt, status)
            .parentExecutionId(parent.id())
            .rootExecutionId(parent.treeRootId())
            .delegationKey("task-" + UUID.randomUUID());
        return executions.save(builder.build());
    }


    /** 맡길 때 모델이 준 일의 이름을 적는다. */
    public void title(AgentExecution execution, String title) {
        jdbc.update("UPDATE agent_execution SET task_title = ? WHERE id = ?", title, execution.id());
    }


    /** 그 실행을 사람이 없는 실행(예약 작업, 살펴보기)으로 적는다. */
    public void unattended(AgentExecution execution) {
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", execution.id());
    }


    public void failWith(AgentExecution execution, String errorCode) {
        jdbc.update("UPDATE agent_execution SET status = 'FAILED', error_code = ? WHERE id = ?", errorCode, execution.id());
    }


    public ChatMessage answer(Conversation conversation, AgentExecution execution, String content, Instant at) {
        return messages.save(ChatMessage.fromAssistant(conversation.id(), content, execution.id(), at));
    }


    /** 알림 줄이다. 맡긴 일의 결과 도착 알림 줄처럼 쓴다. */
    public ChatMessage notice(Conversation conversation, String content, Instant at) {
        return messages.save(ChatMessage.fromSystem(conversation.id(), content, at));
    }


    /** 사람의 글이다. */
    public ChatMessage said(Conversation conversation, CurrentUser owner, String content, Instant at) {
        return messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), content, at));
    }


    /** 답 메시지에 묶인 HTML 결과물 행이다. {@code deletedAt} 이 있으면 정리가 지운 행이다. 행 번호를 돌려준다. */
    public Long htmlArtifact(Conversation conversation, ChatMessage answer, String path, Instant at, Instant deletedAt) {
        jdbc.update("INSERT INTO chat_artifact (conversation_id, message_id, path, byte_size, created_at, deleted_at, auto_vault_attempts)"
            + " VALUES (?, ?, ?, 10, ?, ?, 0)", conversation.id(), answer.id(), path, Timestamp.from(at),
            deletedAt == null ? null : Timestamp.from(deletedAt));
        return jdbc.queryForObject("SELECT MAX(id) FROM chat_artifact WHERE conversation_id = ?", Long.class, conversation.id());
    }


    /** 넣기 도구가 「내 파일」 에 넣고 그 답에 묶은 보관 뿌리 행이다. 행 번호를 돌려준다. */
    public Long putFile(CurrentUser owner, Conversation conversation, ChatMessage answer, String path, Instant at) {
        jdbc.update("INSERT INTO chat_artifact (conversation_id, path, byte_size, created_at, vault_user_id, vault_fingerprint,"
            + " auto_vault_attempts, vault_message_id, vault_origin) VALUES (?, ?, 10, ?, ?, ?, 0, ?, 'PUT')", conversation.id(), path,
            Timestamp.from(at), owner.id(), UUID.randomUUID().toString().replace("-", ""), answer.id());
        return jdbc.queryForObject("SELECT MAX(id) FROM chat_artifact WHERE conversation_id = ?", Long.class, conversation.id());
    }


    /** 닫은(또는 그 밖의 상태의) 할 일 한 줄이다. */
    public UUID followUp(CurrentUser owner, Conversation conversation, AgentExecution proposedBy, String title, String status,
        Instant closedAt) {
        UUID publicId = UUID.randomUUID();
        Instant created = closedAt == null ? Instant.parse("2026-11-01T00:00:00Z") : closedAt.minusSeconds(3600);
        jdbc.update("INSERT INTO follow_up (public_id, user_id, conversation_id, proposed_by_execution_id, title, title_key, waiting,"
            + " status, open_marker, created_at, updated_at, closed_at) VALUES (?, ?, ?, ?, ?, ?, FALSE, ?, ?, ?, ?, ?)",
            bytes(publicId), owner.id(), conversation == null ? null : conversation.id(), proposedBy == null ? null : proposedBy.id(), title,
            UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", ""), status,
            "OPEN".equals(status) ? 1 : null, Timestamp.from(created), Timestamp.from(created),
            closedAt == null ? null : Timestamp.from(closedAt));
        return publicId;
    }


    /**
     * 승인 줄이다. {@code decidedAt} 이 있으면 사람이 승인을 누른 줄이다.
     *
     * @param risk {@code WRITE}, {@code FINANCIAL} 같은 위험도
     */
    public UUID action(AgentExecution origin, String connectorId, String toolName, String risk, String status, Instant decidedAt,
        Instant executedAt) {
        UUID publicId = UUID.randomUUID();
        Instant createdAt = decidedAt == null ? origin.startedAt() : decidedAt.minusSeconds(60);
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, args_json, created_at, decided_at,"
                + " executed_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'NEEDS_APPROVAL', FALSE, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            bytes(publicId), origin.userId(), origin.agentId(), connectorId, toolName, "mcp__" + connectorId + "__" + toolName, risk,
            status, origin.id(), origin.conversationId(), UUID.randomUUID().toString(), "0".repeat(64), "{\"to\":\"a@example.com\"}",
            Timestamp.from(createdAt), decidedAt == null ? null : Timestamp.from(decidedAt),
            executedAt == null ? null : Timestamp.from(executedAt));
        return publicId;
    }


    /** 승인 줄의 까닭 코드와 확인 시각을 바꾼다. 시스템이 거절한 줄이나 주인이 확인한 줄을 만든다. */
    public void refuse(UUID actionId, String errorCode, Instant acknowledgedAt) {
        jdbc.update("UPDATE connector_action SET error_code = ?, acknowledged_at = ? WHERE public_id = ?", errorCode,
            acknowledgedAt == null ? null : Timestamp.from(acknowledgedAt), bytes(actionId));
    }


    /** 승인 줄에 주인이 확인한 시각을 적는다. */
    public void acknowledge(UUID actionId, Instant at) {
        jdbc.update("UPDATE connector_action SET acknowledged_at = ? WHERE public_id = ?", Timestamp.from(at), bytes(actionId));
    }


    /** 승인 줄에 로그인 넘기기를 적는다. {@code closedAt} 이 null 이면 열린 넘기기다. */
    public void handoffOn(UUID actionId, Instant at, Instant closedAt) {
        jdbc.update("UPDATE connector_action SET handoff_need = 'LOGIN', handoff_at = ?, handoff_closed_at = ? WHERE public_id = ?",
            Timestamp.from(at), closedAt == null ? null : Timestamp.from(closedAt), bytes(actionId));
    }


    /** 플러그인이 사람에게 화면을 넘긴 줄이다. {@code closedAt} 이 있으면 {@code outcome} 으로 닫았다. */
    public UUID handoff(AgentExecution origin, Instant at, Instant closedAt, String outcome) {
        UUID publicId = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need, handoff_at,"
                + " handoff_closed_at, handoff_outcome) VALUES (?, ?, ?, 'naver-shopping', 'search_products',"
                + " 'mcp__naver_shopping__search_products', 'READ', 'ALLOWED', TRUE, ?, ?, ?, ?, ?, 'LOGIN', ?, ?, ?)",
            bytes(publicId), origin.userId(), origin.agentId(), origin.id(), origin.conversationId(), UUID.randomUUID().toString(),
            "0".repeat(64), Timestamp.from(at), Timestamp.from(at), closedAt == null ? null : Timestamp.from(closedAt), outcome);
        return publicId;
    }


    /** 시간이 지나 닫혔고 다시 열 수 있는 로그인 카드다. 만료 점검이 남기는 모양과 같다. */
    public UUID expiredLogin(AgentExecution origin, Instant at, Instant closedAt) {
        UUID publicId = handoff(origin, at, closedAt, "LOGIN_EXPIRED");
        loginDispatch(publicId, "REOPENABLE");
        return publicId;
    }


    /** 로그인 카드의 진행 표시를 바꾼다. 만료된 카드면 다시 열기 상태다. */
    public void loginDispatch(UUID actionId, String dispatch) {
        jdbc.update("UPDATE connector_action SET login_dispatch = ? WHERE public_id = ?", dispatch, bytes(actionId));
    }


    /**
     * 작업 기록 한 줄이다. {@code result} 가 null 이면 확인 중이다.
     *
     * @param kind {@code WRITE}, {@code SEND}, {@code BROWSER}, {@code SHELL}, {@code SECRET}
     */
    public UUID workLog(AgentExecution execution, UUID conversationPublicId, String kind, String sourceKey, String summary,
        String result, Instant resultAt) {
        UUID publicId = UUID.randomUUID();
        Instant occurredAt = resultAt == null ? execution.startedAt() : resultAt.minusSeconds(5);
        jdbc.update("INSERT INTO work_log (public_id, user_id, agent_id, agent_name, conversation_public_id, execution_id, kind, target,"
            + " summary, source_key, occurred_at, result, result_at) VALUES (?, ?, ?, '비서', ?, ?, ?, 'Gmail', ?, ?, ?, ?, ?)",
            bytes(publicId), execution.userId(), execution.agentId(), conversationPublicId == null ? null : bytes(conversationPublicId),
            execution.id(), kind, summary, sourceKey, Timestamp.from(occurredAt), result,
            resultAt == null ? null : Timestamp.from(resultAt));
        return publicId;
    }


    public void cleanup() {
        for (Long userId : created) {
            jdbc.update("DELETE FROM work_log WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM notification WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM connector_action WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM follow_up WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM result_delivery WHERE conversation_id IN (SELECT id FROM conversation WHERE user_id = ?)", userId);
            jdbc.update("DELETE FROM delegated_subtask WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM chat_artifact WHERE conversation_id IN (SELECT id FROM conversation WHERE user_id = ?)", userId);
            jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE user_id = ?)", userId);
            jdbc.update("DELETE FROM agent_execution WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM conversation WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM agent WHERE owner_user_id = ?", userId);
            jdbc.update("DELETE FROM app_user WHERE id = ?", userId);
        }
        created.clear();
    }


    private AgentExecution save(CurrentUser owner, Agent agent, Conversation conversation, AgentExecution parent, Instant startedAt,
        Instant finishedAt, ExecutionStatus status) {
        return executions.save(builder(owner.id(), agent, conversation.id(), startedAt, finishedAt, status).build());
    }


    private static AgentExecution.Builder builder(Long userId, Agent agent, Long conversationId, Instant startedAt, Instant finishedAt,
        ExecutionStatus status) {
        AgentExecution.Builder builder = AgentExecution.builder()
            .userId(userId)
            .agentId(agent.id())
            .conversationId(conversationId)
            .profileName(agent.hermesProfile())
            .hermesSessionId("fos-" + UUID.randomUUID())
            .costMode(CostMode.SUBSCRIPTION)
            .status(status);
        return finishedAt == null ? builder.startedAt(startedAt) : builder.timing(startedAt, finishedAt);
    }


    public static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
