package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.chat.attachment.infra.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.infra.ResultDeliveryRepository;
import com.bifos.assistant.connector.approval.application.ConnectorActionResultSource;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.port.ConnectorExecutionUnknown;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.infra.HermesRunEventStream;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorAppearance;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.hermes.application.dto.ConnectorUnknownDetail;
import com.bifos.assistant.hermes.application.dto.ConnectorUnknownErrors;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.PendingQueueFixtures;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.DelegationWakeEnabled;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 승인해 실행한 결과의 전달을 다시 전달하면 승인 줄에 저장된 결과만 다시 읽고 커넥터를 다시 부르지 않는지 본다(ADR-050,
 * ADR-075).
 *
 * <p>구성은 {@link ConnectorActionDeliveryTest} 와 같게 둔다. 같은 Spring 컨텍스트를 써서 컨텍스트 수를 늘리지 않는다. 승인은
 * 실제 승인 경로로 하고, 커넥터 실행은 대역이 답한다.
 *
 * <p>카탈로그 캐시는 그 컨텍스트가 함께 쓴다. 이 검사의 커넥터는 다른 검사가 쓰지 않는 번호라, 여기서 읽은 카탈로그가 남아도
 * 다른 검사에는 그 커넥터의 manifest 가 없는 것으로 보여 카탈로그를 읽지 못했을 때와 같다. 반대로 다른 검사가 남긴 읽기 실패는
 * 잠시 기억되므로 준비에서 그 기억이 지나기를 기다린다.
 */
@BackendIntegrationTest
@DelegationWakeEnabled
class ConnectorDeliveryRetryTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String CONNECTOR = "retry-notes";
    private static final String WRITE = "write_note";

    /** MCP 서버 이름이 {@code demo} 라 등록 이름은 {@code mcp__demo__write_note} 다. 승인을 받는 쓰기 도구 하나를 선언한다. */
    private static final ConnectorManifest MANIFEST = new ConnectorManifest(
        CONNECTOR,
        "다시 전달 검사용 메모",
        "",
        List.of(),
        "list_scopes",
        "demo",
        2,
        List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool(WRITE, "WRITE", "required", "메모 쓰기", null)),
        List.of(),
        ConnectorAppearance.NONE,
        false,
        false,
        null,
        null,
        null,
        null,
        new ConnectorUnknownErrors(Map.of("CAREER_OUTCOME_UNKNOWN", "attemptId", "PLAIN_OUTCOME_UNKNOWN", "")));

    /** {@code ConnectorActionResultSource} 의 입력 글이다. 상수는 package-private 이라 글로 견준다. */
    private static final String UNKNOWN_INPUT = "실행 여부를 알 수 없다. 다시 실행하지 말고 사용자에게 확인을 부탁한다.";

    @Autowired
    HermesRunEventStream eventStream;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    ChatService chat;

    @Autowired
    ConnectorActionService actionService;

    @Autowired
    ConnectorActionResultSource resultSource;

    @Autowired
    ConnectorCatalogCache catalog;

    @Autowired
    TurnCancellation turns;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ChatAttachmentRepository attachmentRows;

    @Autowired
    PendingMessageStore pendingRows;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    MemoryRepository memories;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    ResultDeliveryRepository deliveries;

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
        awaitAllIdle();
        stub().reset();
        jdbc.update("DELETE FROM connector_action");
        bindings.deleteAll();
        connections.deleteAll();
        deliveries.deleteAll();
        PendingQueueFixtures.clearAll(jdbc);
        executionEvents.deleteAll();
        executions.deleteAll();
        attachmentRows.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        memories.deleteAll();
        users.deleteAll();
        when(connector.readCatalog()).thenReturn(List.of(MANIFEST));
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(CallResult.success(JSON.readTree("{\"saved\":true}")));
        awaitCatalogReadable();

        AppUser user = users.save(AppUser.of("dad@example.com", "dad", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        chief = agents.save(agent("dad", "비서", user.id()));
        // 승인 줄은 판정한 실행의 에이전트(chief)에 붙은 바인딩의 profile 에서 실행한다.
        ConnectorConnection connection = ConnectorConnection.pending(user.id(), CONNECTOR, Instant.now());
        connection.ready(Instant.now());
        connection = connections.save(connection);
        ConnectorBinding binding = ConnectorBinding.pending(chief, connection, "demo", Instant.now());
        binding.ready(Instant.now());
        bindings.save(binding);
        conversation = conversations.save(Conversation.startedBy(dad.id(), "대화", chief.id(), Instant.now()));
        root = executions.save(AgentExecution.builder()
            .userId(dad.id())
            .conversationId(conversation.id())
            .agentId(chief.id())
            .profileName("dad")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now())
            .build());
    }


    @AfterEach
    void tearDown() {
        awaitAllIdle();
        jdbc.update("DELETE FROM connector_action");
        // 바인딩 줄이 에이전트를 가리켜 남겨 두면 같은 컨텍스트의 다른 검사가 에이전트를 지우지 못한다.
        bindings.deleteAll();
        connections.deleteAll();
    }


    @Test
    @DisplayName("승인해 실행한 결과의 자동 turn 이 실패한 뒤 다시 전달하면 저장된 결과로 같은 입력을 보내고 커넥터는 다시 부르지 않는다")
    void retriesApprovedResultWithoutExecutingAgain() {
        ResultDelivery delivery = failedDeliveryOf(approved());
        verify(connector, times(1)).execute(anyString(), anyString(), anyString(), anyString());

        chat.retryDelivery(dad, conversation.id(), delivery.id(), event -> {
        });

        verify(connector, times(1)).execute(anyString(), anyString(), anyString(), anyString());
        List<HermesRunCommand> received = stub().received();
        assertThat(received).hasSize(2);
        assertThat(received.get(1).input())
            .contains("승인한 동작의 결과가 도착했다.")
            .contains("<external-data>\n{\"saved\":true}\n</external-data>")
            .isEqualTo(received.get(0).input());
        assertThat(deliveries.findById(delivery.id()).orElseThrow().status()).isEqualTo(DeliveryStatus.DELIVERED);
    }


    @Test
    @DisplayName("결과를 모르는 UNKNOWN 승인 결과를 다시 전달하면 다시 실행하지 말라는 입력을 보내고 커넥터는 한 번만 불린다")
    void retriesUnknownResultWithDoNotRunAgainInput() {
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenThrow(new ConnectorExecutionUnknown());
        ResultDelivery delivery = failedDeliveryOf(approved());

        chat.retryDelivery(dad, conversation.id(), delivery.id(), event -> {
        });

        verify(connector, times(1)).execute(anyString(), anyString(), anyString(), anyString());
        List<HermesRunCommand> received = stub().received();
        assertThat(received).hasSize(2);
        assertThat(received.get(1).input())
            .contains("[출처: 승인한 동작, 동작: 메모 쓰기, 상태: UNKNOWN, 끝난 시각: ")
            .contains("]\n" + UNKNOWN_INPUT);
        assertThat(deliveries.findById(delivery.id()).orElseThrow().status()).isEqualTo(DeliveryStatus.DELIVERED);
    }


    @Test
    @DisplayName("결과를 모르는 승인 결과에 커넥터가 선언한 오류 코드와 재시도 식별자를 싣고 다시 전달해도 같은 입력이다")
    void carriesDeclaredCodeAndRetryIdentifierOnUnknownResult() {
        String attemptId = "0b7f3c1e-5d2a-4c8e-9f61-2a3b4c5d6e7f";
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenThrow(new ConnectorExecutionUnknown(
                new ConnectorUnknownDetail("CAREER_OUTCOME_UNKNOWN", "attemptId", attemptId)));
        ResultDelivery delivery = failedDeliveryOf(approved());

        chat.retryDelivery(dad, conversation.id(), delivery.id(), event -> {
        });

        verify(connector, times(1)).execute(anyString(), anyString(), anyString(), anyString());
        List<HermesRunCommand> received = stub().received();
        assertThat(received).hasSize(2);
        assertThat(received.get(1).input())
            .contains("상태: UNKNOWN, 오류 코드: CAREER_OUTCOME_UNKNOWN, 재시도 식별자: attemptId=" + attemptId + ", 끝난 시각: ")
            .contains("]\n" + UNKNOWN_INPUT + "\n재시도: 커넥터 스킬이 같은 식별자로 다시 보내 결과를 확인하라고 안내하면,")
            .doesNotContain("<external-data>")
            .isEqualTo(received.get(0).input());
    }


    @Test
    @DisplayName("재시도 식별자 없이 코드만 남은 결과를 모르는 승인 결과는 오류 코드만 싣고 재시도 안내 줄을 싣지 않는다")
    void carriesCodeWithoutRetryLineWhenNoIdentifier() {
        when(connector.execute(anyString(), anyString(), anyString(), anyString()))
            .thenThrow(new ConnectorExecutionUnknown(new ConnectorUnknownDetail("PLAIN_OUTCOME_UNKNOWN", null, null)));
        ResultDelivery delivery = failedDeliveryOf(approved());

        chat.retryDelivery(dad, conversation.id(), delivery.id(), event -> {
        });

        List<HermesRunCommand> received = stub().received();
        assertThat(received).hasSize(2);
        assertThat(received.get(1).input())
            .contains("상태: UNKNOWN, 오류 코드: PLAIN_OUTCOME_UNKNOWN, 끝난 시각: ")
            .contains("]\n" + UNKNOWN_INPUT)
            .doesNotContain("재시도")
            .isEqualTo(received.get(0).input());
    }


    @Test
    @DisplayName("다른 사용자의 승인 줄 열쇠와 UUID 가 아닌 열쇠는 다시 읽지 않는다")
    void readsOnlyOwnActionsByKey() {
        AppUser mom = users.save(AppUser.of("mom@example.com", "mom", 1L, UserRole.MEMBER));
        UUID momsAction = insertAction(mom.id(), "SUCCEEDED", "{\"saved\":true}");
        UUID dadsAction = insertAction(dad.id(), "SUCCEEDED", "{\"saved\":true}");

        assertThat(resultSource.resultsFor(conversation.id(), dad.id(), List.of(momsAction.toString())))
            .as("다른 사용자의 승인 줄")
            .isEmpty();
        assertThat(resultSource.resultsFor(conversation.id(), dad.id(), List.of("not-a-uuid", dadsAction.toString())))
            .extracting(AutoTurnResult::key)
            .containsExactly(dadsAction.toString());
    }


    @Test
    @DisplayName("승인한 동작의 결과는 그 승인을 요청한 실행이 사람이 시작한 일에서 나왔는지를 따르고, 그 실행을 찾지 못하면 사람이 시작하지 않은 것으로 본다")
    void resultFollowsOriginOfRequestingExecution() {
        String action = insertAction(dad.id(), "SUCCEEDED", "{\"saved\":true}").toString();

        jdbc.update("UPDATE agent_execution SET from_unattended_work = FALSE WHERE id = ?", root.id());
        assertThat(resultSource.resultsFor(conversation.id(), dad.id(), List.of(action))).singleElement()
            .extracting(AutoTurnResult::fromUnattendedWork).isEqualTo(false);

        jdbc.update("UPDATE agent_execution SET from_unattended_work = TRUE WHERE id = ?", root.id());
        assertThat(resultSource.resultsFor(conversation.id(), dad.id(), List.of(action))).singleElement()
            .extracting(AutoTurnResult::fromUnattendedWork).isEqualTo(true);

        jdbc.update("UPDATE connector_action SET origin_execution_id = ?", root.id() + 1_000_000L);
        assertThat(resultSource.resultsFor(conversation.id(), dad.id(), List.of(action))).singleElement()
            .extracting(AutoTurnResult::fromUnattendedWork).as("요청한 실행이 없는 줄").isEqualTo(true);
    }


    /** 승인 줄을 하나 만들고 실제 승인 경로로 승인한다. 대역 커넥터가 실행에 답한다. */
    private UUID approved() {
        UUID actionId = insertAction(dad.id(), "PENDING", null);
        stub().willReturn(result("auto", "failed", null));
        actionService.approve(dad, actionId, null);
        return actionId;
    }


    /** 승인 결과의 자동 turn 이 provider 실패로 끝나기를 기다려 그 묶음을 돌려준다. 다시 전달 때는 완료로 답한다. */
    private ResultDelivery failedDeliveryOf(UUID actionId) {
        awaitReceived(1);
        awaitIdle(conversation.id());
        List<ResultDelivery> rows = deliveries.findAll();
        assertThat(rows).as("승인 결과 %s 의 전달 묶음", actionId).hasSize(1);
        assertThat(rows.getFirst().status()).as("첫 시도가 실패한 묶음").isEqualTo(DeliveryStatus.FAILED);
        stub().willReturn(result("retry", "completed", "다시 정리한 답"));
        return rows.getFirst();
    }


    /** 이 검사의 커넥터로 승인 줄 하나를 그 상태로 넣는다. 승인 줄을 만드는 길은 다른 검사가 본다. */
    private UUID insertAction(Long userId, String status, String resultText) {
        UUID actionId = UUID.randomUUID();
        jdbc.update(
            """
                INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk,
                    approval_mode, decision, passed, status, origin_execution_id, conversation_id, dedupe_key,
                    args_json, args_sha256, expires_at, result_text, error_code, created_at)
                VALUES (?, ?, ?, ?, ?, 'mcp__demo__write_note', 'WRITE', 'REQUIRED', 'NEEDS_APPROVAL',
                    FALSE, ?, ?, ?, ?, '{"text":"안녕"}', ?, ?, ?, NULL, CURRENT_TIMESTAMP(6))
                """,
            bytes(actionId),
            userId,
            chief.id(),
            CONNECTOR,
            WRITE,
            status,
            root.id(),
            conversation.id(),
            UUID.randomUUID().toString(),
            Sha256.hex("{\"text\":\"안녕\"}"),
            Timestamp.from(Instant.now().plus(Duration.ofHours(24))),
            resultText);
        return actionId;
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16)
            .putLong(id.getMostSignificantBits())
            .putLong(id.getLeastSignificantBits())
            .array();
    }


    private static Agent agent(String code, String name, Long ownerId) {
        return Agent.of(
            code,
            name,
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            ownerId);
    }


    private static HermesRunResult result(String runId, String status, String output) {
        return HermesRunResult.of(runId, "session", status, output, "model", "provider", TokenUsage.empty());
    }


    /**
     * 카탈로그 캐시가 이 검사의 manifest 를 낼 때까지 기다린다.
     *
     * <p>같은 컨텍스트의 다른 검사는 카탈로그 읽기를 실패시킨다. 캐시는 그 실패를 실제 시계로 잠시 기억하므로, 그 사이에는 이
     * 검사의 대역 답을 읽지 않는다.
     */
    private void awaitCatalogReadable() {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (true) {
            try {
                if (catalog.find(CONNECTOR).isPresent()) {
                    return;
                }
            } catch (RuntimeException ex) {
                // 앞 검사가 남긴 읽기 실패를 기억하는 동안이다.
            }
            if (System.nanoTime() > deadline) {
                fail("카탈로그 캐시가 %s 안에 %s 의 manifest 를 내지 않았다", WAIT_LIMIT, CONNECTOR);
            }
            pause(100);
        }
    }


    private void awaitReceived(int count) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (stub().received().size() < count) {
            if (System.nanoTime() > deadline) {
                fail(
                    "Hermes 가 %d 번 받지 못했다 received=%d",
                    count, stub().received().size());
            }
            pause(10);
        }
    }


    private void awaitAllIdle() {
        conversations.findAll().forEach(it -> awaitIdle(it.id()));
    }


    private void awaitIdle(Long conversationId) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (turns.markOf(conversationId).running()) {
            if (System.nanoTime() > deadline) {
                fail("대화 %d 의 turn 이 %s 안에 끝나지 않았다", conversationId, WAIT_LIMIT);
            }
            pause(10);
        }
    }


    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fail("기다리는 중에 끊겼다");
        }
    }
}
