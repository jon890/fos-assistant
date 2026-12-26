package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.connector.action.application.ControlPlaneApprovals;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.DelegationWakeEnabled;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 사람이 연 흐름에서 승인한 「내 브라우저」 승인 카드의 결과가 자동 turn 으로 이어지고, 그 밖의 줄은 알림 줄로만 남는지 본다
 * (docs/features/browser/profile-browser-sync/design.md 의 「두 번째 PR 승인한 카드로 이어 가기」, ADR-20261201 / browser-approval-wake).
 *
 * <p>끝난 줄을 직접 넣고 사건을 내는 사례와, 카드를 띄워 실제로 승인하는 사례가 있다. 승인하는 사례는 브라우저가 없어 실행기가 스위치 판정으로
 * 실패하고({@code switched_off}) 그 실패가 이어 가기를 탄다. 자동 turn 은 테스트 스레드 밖에서 돌므로 끝날 때까지 기다린다.
 */
@BackendIntegrationTest
@DelegationWakeEnabled
class ControlPlaneBrowserWakeTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    ConnectorActionService actionService;

    @Autowired
    ControlPlaneApprovals approvals;

    @Autowired
    TurnCancellation turns;

    @Autowired
    ApplicationEventPublisher publisher;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    JdbcTemplate jdbc;

    private CurrentUser dad;
    private Agent chief;
    private Conversation conversation;
    private AgentExecution root;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        stub().reset();
        jdbc.update("DELETE FROM connector_action");
        when(connector.readCatalog()).thenThrow(new IllegalStateException());
        AppUser user = users.save(AppUser.of("browser-wake-" + UUID.randomUUID() + "@example.com", "dad", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        chief = agents.save(agent("browser-wake-" + UUID.randomUUID(), "비서", user.id()));
        conversation = conversations.save(Conversation.startedForRoom(dad.id(), "대화", chief.id(), Instant.now()));
        root = executions.save(execution(chief.id()));
        stub().willReturn(HermesRunResult.of("auto", "session", "completed", "이어서 할게요", "model", "provider", TokenUsage.empty()));
    }


    @AfterEach
    void tearDown() {
        awaitIdle();
        jdbc.update("DELETE FROM connector_action");
    }


    @Test
    @DisplayName("사람이 연 대화의 화면 조작 결과는 알림 줄에 결과 글을 남기고 자동 turn 을 열며, 입력에 상태와 결과 글이 들고 다시 전하지 않는다")
    void succeededCardContinues() {
        UUID actionId = line("SUCCEEDED", "조작 3개를 했어요", null, chief.id(), root.id());

        changed(actionId);
        awaitIdle();

        assertThat(history()).extracting(ChatMessage::role, ChatMessage::content)
            .containsExactly(tuple(MessageRole.SYSTEM, "조작 3개를 했어요"),
                tuple(MessageRole.ASSISTANT, "이어서 할게요"));
        assertThat(input()).contains("동작: 브라우저 화면 조작, 상태: SUCCEEDED").endsWith("\n조작 3개를 했어요").doesNotContain("요청한 에이전트");
        changed(actionId);
        awaitIdle();
        assertThat(stub().received()).hasSize(1);
    }


    @Test
    @DisplayName("화면이 달라 하지 않은 실패와 결과를 모르는 줄도 이어 가고, 실패는 오류 코드를, 결과를 모르는 줄은 확인을 부탁하는 안내를 입력에 넣는다")
    void failedAndUnknownCardsContinue() {
        changed(line("FAILED", "화면이 승인하실 때와 달라져 아무것도 하지 않았어요", "screen_changed", chief.id(), root.id()));
        awaitIdle();
        assertThat(input()).contains("상태: FAILED, 오류: screen_changed").endsWith("아무것도 하지 않았어요");

        stub().reset();
        stub().willReturn(HermesRunResult.of("auto", "session", "completed", "확인할게요", "model", "provider", TokenUsage.empty()));
        changed(line("UNKNOWN", null, "control_plane_failed", chief.id(), root.id()));
        awaitIdle();
        assertThat(history()).extracting(ChatMessage::content).contains("「브라우저 화면 조작」 요청의 결과를 확인하지 못했어요. 내 브라우저 화면에서 상태를 확인해 주세요");
        assertThat(input()).contains("상태: UNKNOWN").endsWith("실행 여부를 알 수 없다. 다시 실행하지 말고 사용자에게 확인을 부탁한다.");
    }


    @Test
    @DisplayName("거절, 만료, 넘긴 카드, 사람이 쥐었거나 가져간 결과, 사람 없는 트리의 카드는 알림 줄만 남기고 자동 turn 을 열지 않는다")
    void otherLinesLeaveNoticeOnly() {
        changed(line("REJECTED", null, null, chief.id(), root.id()));
        changed(line("EXPIRED", null, null, chief.id(), root.id()));
        changed(line("FAILED", "직접 쓰고 계신 화면의 카드를 마친 뒤 다시 부탁해 주세요", "human_held", chief.id(), root.id()));
        changed(line("FAILED", "직접 하시겠다고 해서 조작 1개까지 하고 멈췄어요", "taken_over", chief.id(), root.id()));
        UUID handed = line("SUCCEEDED", "조작 1개를 했어요. 마지막 단추는 직접 눌러 주세요", null, chief.id(), root.id());
        jdbc.update("UPDATE connector_action SET handoff_need = 'HUMAN_STEP', handoff_tab = 'T1', handoff_at = CURRENT_TIMESTAMP(6) WHERE public_id = ?",
            bytes(handed));
        changed(handed);
        AgentExecution scheduled = executions.save(execution(chief.id()));
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", scheduled.id());
        changed(line("SUCCEEDED", "조작 2개를 했어요", null, chief.id(), scheduled.id()));
        awaitIdle();

        assertThat(stub().received()).isEmpty();
        assertThat(history()).extracting(ChatMessage::role).containsOnly(MessageRole.SYSTEM);
        assertThat(history()).extracting(ChatMessage::content).contains("직접 쓰고 계신 화면의 카드를 마친 뒤 다시 부탁해 주세요",
            "조작 1개를 했어요. 마지막 단추는 직접 눌러 주세요", "조작 2개를 했어요");
        assertThat(history()).hasSize(6);
    }


    @Test
    @DisplayName("다른 에이전트가 요청한 카드의 결과는 대화의 에이전트가 받고, 입력에 요청한 에이전트의 이름과 그 에이전트에게 이어 맡기라는 줄이 든다")
    void delegatedCardNamesRequester() {
        Agent worker = agents.save(agent("browser-wake-worker-" + UUID.randomUUID(), "커리어 담당", dad.id()));
        AgentExecution child = executions.save(AgentExecution.builder()
            .userId(dad.id())
            .conversationId(conversation.id())
            .agentId(worker.id())
            .parentExecutionId(root.id())
            .rootExecutionId(root.treeRootId())
            .profileName(worker.hermesProfile())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now())
            .build());

        changed(line("SUCCEEDED", "조작 2개를 했어요", null, worker.id(), child.id()));
        awaitIdle();

        assertThat(input()).contains("요청한 에이전트: 커리어 담당").contains("그 에이전트에게 이 결과를 넘겨 이어서 맡긴다");
    }


    @Test
    @DisplayName("앞 자동 turn 이 띄운 카드를 사람이 승인하는 것을 사용자 메시지 없이 열한 번 되풀이해도, 승인할 때마다 연속 상한을 새로 세어 열한 번째 자동 turn 까지 열린다")
    void approvalsResetAutoTurnLimit() {
        AgentExecution origin = root;
        for (int i = 1; i <= 11; i++) {
            Map<String, String> args = new LinkedHashMap<>();
            args.put("page", "프로필 · www.example.com");
            args.put("steps", "1. 「저장」 누르기");
            args.put("tab_id", "T1");
            args.put("screen", "S" + i);
            args.put("plan", "[{\"ref\":\"e1\",\"action\":\"click\"}]");
            var card = approvals.request(dad, origin.id(), ControlPlaneActions.BROWSER_PAGE_ACT, "card-" + i, args);

            actionService.approve(dad, card.actionId(), null, false);
            awaitIdle();

            assertThat(stub().received()).as(i + "번째 카드").hasSize(i);
            origin = executions.findAll().stream().filter(each -> conversation.id().equals(each.conversationId()))
                .max(Comparator.comparing(AgentExecution::id)).orElseThrow();
        }
        assertThat(stub().received().getLast().input()).contains("오류: switched_off");
        assertThat(conversations.findById(conversation.id()).orElseThrow().autoTurnCount()).isEqualTo(1);
    }


    private UUID line(String status, String resultText, String errorCode, Long agentId, Long executionId) {
        UUID actionId = UUID.randomUUID();
        jdbc.update(
            """
                INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk,
                    approval_mode, decision, passed, status, origin_execution_id, conversation_id, dedupe_key,
                    args_json, args_sha256, expires_at, result_text, error_code, executed_at, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 'WRITE', 'ALWAYS', 'NEEDS_APPROVAL',
                    FALSE, ?, ?, ?, ?, '{"page":"화면"}', 'sha', ?, ?, ?, ?, CURRENT_TIMESTAMP(6))
                """,
            bytes(actionId),
            dad.id(),
            agentId,
            ControlPlaneActions.CONNECTOR_ID,
            ControlPlaneActions.BROWSER_PAGE_ACT,
            ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_PAGE_ACT),
            status,
            executionId,
            conversation.id(),
            UUID.randomUUID().toString(),
            Timestamp.from(Instant.now().plus(Duration.ofHours(24))),
            resultText,
            errorCode,
            "PENDING".equals(status) || "REJECTED".equals(status) || "EXPIRED".equals(status) ? null : Timestamp.from(Instant.now()));
        return actionId;
    }


    private AgentExecution execution(Long agentId) {
        return AgentExecution.builder()
            .userId(dad.id())
            .conversationId(conversation.id())
            .agentId(agentId)
            .profileName(chief.hermesProfile())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now())
            .build();
    }


    private void changed(UUID actionId) {
        publisher.publishEvent(new ConnectorActionChanged(conversation.id(), actionId));
    }


    private List<ChatMessage> history() {
        return messages.findByConversationIdOrderByIdAsc(conversation.id());
    }


    private String input() {
        assertThat(stub().received()).as("자동 turn 이 Hermes 에 보낸 것").hasSize(1);
        return stub().received().getFirst().input();
    }


    private void awaitIdle() {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (turns.markOf(conversation.id()).running()) {
            if (System.nanoTime() > deadline) {
                fail("turn 이 %s 안에 끝나지 않았다", WAIT_LIMIT);
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                fail("기다리는 중에 끊겼다");
            }
        }
    }


    private static Agent agent(String code, String name, Long ownerId) {
        return Agent.of(code, name, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE, ownerId);
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
