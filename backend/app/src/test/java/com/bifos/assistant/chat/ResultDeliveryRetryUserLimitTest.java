package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.delivery.infra.repository.ResultDeliveryRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryAttemptStatus;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.CapturingTaskScheduler;
import com.bifos.assistant.testsupport.DelegationWakeEnabled;
import com.bifos.assistant.testsupport.SmallExecutionLimit;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;

/**
 * 결과 다시 전달이 사용자 실행 한도에 닿으면 묶음을 바꾸지 않고 다시 시도를 예약하지 않는지 본다(ADR-069, ADR-075).
 *
 * <p>한도를 2 로 두고 그 사용자의 RUNNING 자식 줄 둘로 자리를 채운다. 구성은 {@link DelegationWakeUserLimitTest} 와 같게
 * 둔다. 예약은 기반의 대역 스케줄러가 받는다.
 */
@BackendIntegrationTest
@DelegationWakeEnabled
@SmallExecutionLimit
class ResultDeliveryRetryUserLimitTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);

    @Autowired
    HermesRunEventStream eventStream;

    @Autowired
    CapturingTaskScheduler scheduler;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    @Autowired
    UserExecutionLimiter limiter;

    @Autowired
    ChatService chat;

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
    ExecutionEventRepository executionEvents;

    @Autowired
    MemoryRepository memories;

    @Autowired
    ResultDeliveryRepository deliveries;

    @Autowired
    HermesRunsClient hermes;

    private CurrentUser dad;
    private Agent worker;
    private Conversation conversation;
    private AgentExecution root;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        stub().reset();
        scheduler.capture();
        deliveries.deleteAll();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        memories.deleteAll();
        users.deleteAll();

        AppUser user = users.save(AppUser.of("dad@example.com", "dad", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        Agent chief = agents.save(agent("dad", "비서", user.id()));
        worker = agents.save(agent("worker", "조사원", user.id()));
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


    @Test
    @DisplayName("한도에 닿으면 USER_BUSY 이고 묶음은 FAILED 그대로이며 제출과 예약이 없고, 자리가 나면 다시 전달한다")
    void rejectsRetryAtUserLimitWithoutTouchingDelivery() throws InterruptedException {
        stub().willReturn(result("auto", "failed", null));
        publisher.publishEvent(
            new DelegationFinished(conversation.id(), delegated().id()));
        backgroundTasks.awaitIdle(WAIT_LIMIT);
        ResultDelivery delivery = onlyDelivery();
        assertThat(delivery.status()).as("첫 시도가 실패한 묶음").isEqualTo(DeliveryStatus.FAILED);
        stub().willReturn(result("retry", "completed", "다시 정리한 답"));
        scheduler.clear();
        List<AgentExecution> fillers = fillSlots();

        assertThatThrownBy(() -> chat.retryDelivery(dad, conversation.id(), delivery.id(), event -> {
        }))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.USER_BUSY));
        backgroundTasks.awaitIdle(WAIT_LIMIT);

        ResultDelivery rejected = deliveries.findById(delivery.id()).orElseThrow();
        assertThat(rejected.status()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(rejected.attemptCount()).isEqualTo(1);
        assertThat(rejected.lastAttemptStatus()).isEqualTo(DeliveryAttemptStatus.FAILED);
        assertThat(stub().received()).as("첫 자동 turn 말고 Hermes 제출").hasSize(1);
        assertThat(scheduler.drain()).as("한도로 거절한 다시 전달의 예약").isEmpty();

        executions.deleteAll(fillers);
        chat.retryDelivery(dad, conversation.id(), delivery.id(), event -> {
        });

        assertThat(deliveries.findById(delivery.id()).orElseThrow().status()).isEqualTo(DeliveryStatus.DELIVERED);
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .extracting(ChatMessage::role)
            .as("다시 전달의 알림 줄과 결과 답. 첫 자동 turn 은 알림 줄 없이 실패했다")
            .containsExactly(MessageRole.SYSTEM, MessageRole.ASSISTANT);
        assertThat(limiter.used(dad.id())).as("다시 전달이 끝난 뒤 쥔 자리").isZero();
    }


    private ResultDelivery onlyDelivery() {
        List<ResultDelivery> rows = deliveries.findAll();
        assertThat(rows).as("전달 묶음").hasSize(1);
        return rows.getFirst();
    }


    /** 대화 turn 의 루트가 아닌 RUNNING 줄 둘로 dad 의 자리를 채운다. 대화가 없어 결과로 전해지지 않는다. */
    private List<AgentExecution> fillSlots() {
        List<AgentExecution> fillers = new ArrayList<>();
        for (int index = 0; index < 2; index++) {
            fillers.add(executions.save(AgentExecution.builder()
                .userId(dad.id())
                .agentId(worker.id())
                .parentExecutionId(root.id())
                .rootExecutionId(root.id())
                .profileName("worker")
                .costMode(CostMode.SUBSCRIPTION)
                .status(ExecutionStatus.RUNNING)
                .startedAt(Instant.now())
                .build()));
        }
        assertThat(limiter.used(dad.id())).as("채운 뒤 dad 가 쥔 자리").isEqualTo(2);
        return fillers;
    }


    /** 대화 turn 이 직접 맡긴 끝난 위임 실행 줄을 만든다. */
    private AgentExecution delegated() {
        AgentExecution execution = AgentExecution.builder()
            .userId(dad.id())
            .conversationId(conversation.id())
            .agentId(worker.id())
            .parentExecutionId(root.id())
            .rootExecutionId(root.id())
            .delegationKey(UUID.randomUUID().toString())
            .profileName("worker")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now())
            .build();
        execution.recordOutput("조사 결과");
        return executions.save(execution);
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
}
