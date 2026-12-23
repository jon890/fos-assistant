package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

import com.bifos.assistant.context.domain.UnattendedInstructions;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.attachment.infra.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.chat.delivery.infra.ResultDeliveryRepository;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.DelegationWakeEnabled;
import com.bifos.assistant.testsupport.NativeResultFixtures;
import com.bifos.assistant.testsupport.TestAutoTurnResultSource;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 대화 turn 의 지시문에 이어서 할 일 습관 문서가 드는지를 turn 종류마다 본다(docs/features/proactive/next-step-habit/design.md 의 「사람이 시작한 일인지 판정하기」).
 * 실행 줄에 적힌 값도 함께 본다. 모든 값은 합성이다.
 */
@BackendIntegrationTest
@DelegationWakeEnabled
class NextStepHabitTurnTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    private static final String HABIT = "이어서 할 일: 장부 적기";
    private static final String OTHER = "장부를 두는 곳";

    @Autowired
    MemoryService memoryService;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    TurnCancellation turns;

    @Autowired
    ApplicationEventPublisher publisher;

    @Autowired
    TestAutoTurnResultSource testResults;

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
    private Agent chief;
    private Agent worker;
    private Conversation conversation;
    private AgentExecution root;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        awaitAllIdle();
        stub().reset();
        testResults.reset();
        jdbc.update("DELETE FROM hermes_session_binding");
        deliveries.deleteAll();
        executionEvents.deleteAll();
        executions.deleteAll();
        attachmentRows.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        memories.deleteAll();
        users.deleteAll();

        AppUser user = users.save(AppUser.of("dad@example.com", "dad", 1L, UserRole.MEMBER));
        dad = currentUser(user);
        chief = primaries.make(user, agents.save(agent("dad", "비서", user.id())));
        worker = agents.save(agent("worker", "조사원", user.id()));
        conversation = conversations.save(Conversation.startedForRoom(dad.id(), "대화", chief.id(), Instant.now()));
        root = executions.save(AgentExecution.builder()
            .userId(dad.id())
            .conversationId(conversation.id())
            .agentId(chief.id())
            .profileName("dad")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .fromUnattendedWork(false)
            .startedAt(Instant.now())
            .build());
        memoryService.createDocument(dad, "core", "next-step-purchase", HABIT, "구매가 끝나면 장부에 적을지 제안한다");
        memoryService.createDocument(dad, "core", "ledger", OTHER, "장부는 책상 위 파일이다");
    }


    @AfterEach
    void tearDown() {
        stub().releaseSubmits();
        awaitAllIdle();
        testResults.reset();
    }


    @Test
    @DisplayName("사람이 보낸 메시지의 답에는 습관 문서가 들고, 예약 작업의 답에는 습관 문서만 빠진다")
    void humanTurnSeesHabitAndScheduledTurnDoesNot() {
        stub().willReturn(result("run", "completed", "답"));

        chat.send(dad, conversation.id(), "오늘 할 일을 알려 줘", "dad");
        assertHabit(true);

        scheduledTurn();
        assertHabit(false);
        assertThat(lastInstructions()).as("다른 문서는 그대로 든다").contains(OTHER);
    }


    @Test
    @DisplayName("예약 작업에서 시작한 로그인 뒤 이어 가는 답은 두 번 이어 가도 습관 문서를 받지 않고, 사람 대화에서 시작했으면 두 번 다 받는다")
    void loginContinuationKeepsOrigin() {
        stub().willReturn(result("run", "completed", "로그인해 주세요"));

        Long scheduled = scheduledTurn();
        Long next = continueAfterLogin(scheduled);
        assertHabit(false);
        continueAfterLogin(next);
        assertHabit(false);

        Long human = chat.send(dad, conversation.id(), "주문을 확인해 줘", "dad").executionId();
        next = continueAfterLogin(human);
        assertHabit(true);
        continueAfterLogin(next);
        assertHabit(true);
    }


    @Test
    @DisplayName("답을 받지 못한 질문을 다시 시도하면 사람의 질문은 습관 문서를 받고, 예약 작업의 지시는 받지 않는다")
    void retryKeepsOrigin() {
        stub().willReturn(result("run", "failed", null));
        assertThatThrownBy(() -> chat.send(dad, conversation.id(), "주문을 확인해 줘", "dad")).isInstanceOf(ApiException.class);
        retry();
        assertHabit(true);

        stub().willReturn(result("run", "failed", null));
        assertThatThrownBy(this::scheduledTurn).isInstanceOf(ApiException.class);
        retry();
        assertHabit(false);
    }


    @Test
    @DisplayName("사람이 맡긴 일의 결과를 전하는 답은 처음에도 다시 전할 때도 습관 문서를 받는다")
    void humanDelegationResultSeesHabit() {
        deliverTwice(delegated(root, false));

        assertHabits(true, true);
    }


    @Test
    @DisplayName("예약 작업이 맡긴 일의 결과를 전하는 답은 처음에도 다시 전할 때도 습관 문서를 받지 않는다")
    void scheduledDelegationResultHidesHabit() {
        deliverTwice(delegated(root, true));

        assertHabits(false, false);
    }


    @Test
    @DisplayName("예약 작업 결과를 다시 전한 뒤 첫 시도가 맡긴 하위 실행의 결과를 전하는 답도 습관 문서를 받지 않는다")
    void childOfFirstAttemptKeepsOrigin() {
        deliverTwice(delegated(root, true));
        AgentExecution firstAttempt = executions.findAll().stream()
            .filter(execution -> execution.status() == ExecutionStatus.FAILED).findFirst().orElseThrow();

        AgentExecution child = delegated(firstAttempt, null);
        assertThat(child.startedFromUnattendedWork(executions::findById)).as("맡긴 실행의 값").isTrue();
        publisher.publishEvent(new DelegationFinished(conversation.id(), child.id()));
        awaitIdle(conversation.id());

        assertThat(stub().received()).hasSize(3);
        assertHabit(false);
    }


    @Test
    @DisplayName("Hermes 하위 작업의 결과는 맡긴 실행이 사람 대화면 습관 문서를 받고, 예약 작업이면 처음에도 다시 전할 때도 받지 않는다")
    void nativeResultKeepsOrigin() {
        nativeTwice(root);
        assertHabits(true, true);

        deliveries.deleteAll();
        jdbc.update("DELETE FROM hermes_session_binding");
        stub().reset();
        AgentExecution scheduled = executions.save(execution(chief).fromUnattendedWork(true).build());
        nativeTwice(scheduled);
        assertHabits(false, false);
    }


    @Test
    @DisplayName("사람이 맡긴 결과와 예약 작업이 맡긴 결과를 한 답이 함께 전하면 습관 문서를 받지 않는다")
    void mixedResultsHideHabit() {
        delegated(root, false);
        deliverTwice(delegated(root, true));

        assertHabits(false, false);
    }


    @Test
    @DisplayName("예약 작업에서 시작한 로그인 뒤 이어 가는 답은 두 번 이어 가도 바깥 서비스를 보기만 하고, 사람 대화에서 시작했으면 기준을 받지 않는다")
    void loginContinuationKeepsViewOnly() {
        stub().willReturn(result("run", "completed", "로그인해 주세요"));

        Long scheduled = scheduledTurn();
        assertViewOnly(true);
        Long next = continueAfterLogin(scheduled);
        assertViewOnly(true);
        continueAfterLogin(next);
        assertViewOnly(true);

        Long human = chat.send(dad, conversation.id(), "주문을 확인해 줘", "dad").executionId();
        continueAfterLogin(human);
        assertViewOnly(false);
    }


    @Test
    @DisplayName("사용자가 단추로 연 살펴보기의 로그인 뒤 이어 가는 답은 무인 표시가 있어도 보기만 하는 기준을 받지 않는다")
    void manualCheckContinuationIsNotViewOnly() {
        stub().willReturn(result("run", "completed", "이어서 확인했다"));
        AgentExecution manual = executions.save(execution(chief).fromUnattendedWork(true).viewOnly(false).build());
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", manual.id());

        Long next = continueAfterLogin(manual.id());
        assertViewOnly(false);
        continueAfterLogin(next);
        assertViewOnly(false);
    }


    @Test
    @DisplayName("보기만 하는 값이 비어 있는 옛 예약 작업에서 이어 가는 답도 보기만 한다")
    void continuationOfOldScheduledRunIsViewOnly() {
        stub().willReturn(result("run", "completed", "이어서 확인했다"));
        AgentExecution old = executions.save(execution(chief).build());
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", old.id());

        continueAfterLogin(old.id());

        assertViewOnly(true);
    }


    @Test
    @DisplayName("이어 간 예약 작업이 맡긴 일의 결과를 전하는 답은 보기만 하고, 사용자가 단추로 다시 전하면 기준을 받지 않는다")
    void delegationResultKeepsViewOnlyUntilUserRetries() {
        stub().willReturn(result("run", "completed", "로그인해 주세요"));
        AgentExecution continued = executions.findById(continueAfterLogin(scheduledTurn())).orElseThrow();
        stub().reset();
        AgentExecution child = execution(worker)
            .parentExecutionId(continued.id())
            .rootExecutionId(continued.treeRootId())
            .delegationKey(UUID.randomUUID().toString())
            .fromUnattendedWork(true)
            .viewOnly(true)
            .build();
        child.recordOutput("조사 결과");

        deliverTwice(executions.save(child));

        assertThat(stub().received()).extracting(command -> command.instructions().contains(UnattendedInstructions.SECTION))
            .as("첫 전달과 다시 전달").containsExactly(true, false);
    }


    /** 마지막으로 보낸 지시문에 보기만 하는 기준이 드는지와, 그 실행 줄에 적힌 값이 같은지 본다. */
    private void assertViewOnly(boolean expected) {
        assertThat(lastInstructions().contains(UnattendedInstructions.SECTION)).as("지시문에 보기만 하는 기준이 드는지").isEqualTo(expected);
        assertThat(latest().viewOnly()).as("실행 줄에 적힌 값").isEqualTo(expected);
    }


    private Long scheduledTurn() {
        return chat.runScheduledTurn(dad, conversation.id(), null, "예약 작업", "오늘 할 일을 정리해 줘", null, event -> {
        }).executionId();
    }


    private Long continueAfterLogin(Long originExecutionId) {
        chat.runContinuation(dad, conversation.id(), null, "로그인을 마쳤어요. 이어 가세요", originExecutionId, event -> {
        });
        return latest().id();
    }


    private void retry() {
        stub().willReturn(result("run", "completed", "다시 쓴 답"));
        chat.retryQuestion(dad, conversation.id(), event -> {
        });
    }


    /** 첫 전달을 실패로 끝내고 한 번 다시 전한다. */
    private void deliverTwice(AgentExecution done) {
        stub().willReturn(result("auto", "failed", null));
        publisher.publishEvent(new DelegationFinished(conversation.id(), done.id()));
        awaitIdle(conversation.id());
        ResultDelivery delivery = onlyDelivery();
        assertThat(delivery.status()).as("첫 시도가 실패한 묶음").isEqualTo(DeliveryStatus.FAILED);
        stub().willReturn(result("retry", "completed", "다시 정리한 답"));
        chat.retryDelivery(dad, conversation.id(), delivery.id(), event -> {
        });
    }


    private void nativeTwice(AgentExecution origin) {
        Instant stoppedAt = Instant.now().minusSeconds(60);
        NativeResultFixtures.binding(
            jdbc, origin.profileName(), dad.id(), origin.id(), true, stoppedAt.minusSeconds(60), stoppedAt, "SUCCEEDED", "찾은 결과", "자료 찾기");
        deliverTwice(origin);
    }


    private void assertHabits(boolean first, boolean retried) {
        List<HermesRunCommand> sent = stub().received();
        assertThat(sent).as("첫 전달과 다시 전달").hasSize(2);
        assertThat(sent).extracting(command -> command.instructions().contains(HABIT)).containsExactly(first, retried);
        assertThat(sent).allSatisfy(command -> assertThat(command.instructions()).contains(OTHER));
        assertThat(latest().startedFromUnattendedWork(executions::findById)).isEqualTo(!retried);
    }


    /** 마지막으로 보낸 지시문에 습관 문서가 드는지와, 그 실행 줄에 적힌 값이 같은 판정인지 본다. */
    private void assertHabit(boolean seen) {
        assertThat(lastInstructions().contains(HABIT)).as("지시문에 습관 문서가 드는지").isEqualTo(seen);
        assertThat(latest().startedFromUnattendedWork(id -> Optional.empty())).as("실행 줄에 적힌 값").isEqualTo(!seen);
    }


    private String lastInstructions() {
        return stub().received().getLast().instructions();
    }


    private AgentExecution latest() {
        return executions.findByUserIdOrderByIdDesc(dad.id(), PageRequest.of(0, 1)).getFirst();
    }


    /** {@code origin} 이 맡겨 끝난 위임 실행이다. {@code fromUnattendedWork} 가 null 이면 값이 빈 옛 실행이다. */
    private AgentExecution delegated(AgentExecution origin, Boolean fromUnattendedWork) {
        AgentExecution execution = execution(worker)
            .parentExecutionId(origin.id())
            .rootExecutionId(origin.treeRootId())
            .delegationKey(UUID.randomUUID().toString())
            .fromUnattendedWork(fromUnattendedWork)
            .build();
        execution.recordOutput("조사 결과");
        return executions.save(execution);
    }


    private AgentExecution.Builder execution(Agent agent) {
        return AgentExecution.builder()
            .userId(dad.id())
            .conversationId(conversation.id())
            .agentId(agent.id())
            .profileName(agent.hermesProfile())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now().minusSeconds(300));
    }


    private ResultDelivery onlyDelivery() {
        List<ResultDelivery> rows = deliveries.findAll();
        assertThat(rows).as("전달 묶음").hasSize(1);
        return rows.getFirst();
    }


    private static CurrentUser currentUser(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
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


    private void awaitAllIdle() {
        conversations.findAll().forEach(it -> awaitIdle(it.id()));
    }


    private void awaitIdle(Long conversationId) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (turns.markOf(conversationId).running()) {
            if (System.nanoTime() > deadline) {
                fail("대화 %d 의 turn 이 %s 안에 끝나지 않았다", conversationId, WAIT_LIMIT);
            }
            pause();
        }
    }


    private static void pause() {
        try {
            Thread.sleep(10);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fail("기다리는 중에 끊겼다");
        }
    }
}
