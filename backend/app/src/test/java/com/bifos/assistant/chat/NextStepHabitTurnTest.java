package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.context.domain.UnattendedInstructions;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.attachment.infra.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.chat.delivery.infra.ResultDeliveryRepository;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.CheckAnswer;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.port.CheckTurn;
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
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 대화 turn 의 지시문에 이어서 할 일 습관 문서와 「이어서 할 일」 절이 드는지를 turn 종류마다 본다(docs/features/proactive/next-step-habit/design.md 의 「사람이 시작한 일인지 판정하기」).
 * 실행 줄에 적힌 값도 함께 본다. 모든 값은 합성이다.
 */
@BackendIntegrationTest
@DelegationWakeEnabled
class NextStepHabitTurnTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    private static final String HABIT = "이어서 할 일: 장부 적기";
    private static final String OTHER = "장부를 두는 곳";
    private static final String SECTION = "# 이어서 할 일\n\n";
    /** 이어서 할 일 절과 같은 답에만 드는 「딸린 기록 맞추기」 절이다(docs/features/proactive/linked-change/design.md 의 「두 절의 순서」). */
    private static final String LINKED_SECTION = "# 딸린 기록 맞추기\n\n";

    @Autowired
    MemoryService memoryService;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    PendingMessageService pending;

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
    @DisplayName("비서가 먼저 살펴보는 실행은 이어서 할 일 절과 습관 문서를 받지 않고, 다른 기억은 그대로 받는다")
    void proactiveCheckHidesSectionAndHabit() {
        CheckTurn check = mock(CheckTurn.class);
        when(check.instructions()).thenReturn("살펴보기 지시");
        when(check.input()).thenReturn("새로 알릴 것이 있는지 살펴봐 줘");
        when(check.notifyStart()).thenReturn(true);
        when(check.startNotice()).thenReturn("살펴보기를 시작했어요");
        when(check.memoryCollections()).thenReturn(null);
        when(check.answer(any(), any())).thenReturn(new CheckAnswer("새로 알릴 것이 없어요", true, false));
        stub().willReturn(result("run", "completed", "새로 알릴 것이 없다"));

        chat.runProactiveCheck(dad, conversation.id(), null, check, event -> {
        });

        assertHabit(false);
        assertThat(lastInstructions()).contains(OTHER);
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
    @DisplayName("예약 작업과 그 로그인 뒤 답, 다시 시도한 답은 시키지 않은 맞추기를 하지 말라는 글을 받고, 사람 대화의 답은 받지 않는다")
    void unattendedTurnsNeverProposeLinkedRecords() {
        stub().willReturn(result("run", "completed", "로그인해 주세요"));
        Long scheduled = scheduledTurn();
        assertNoLinkedRecords(true);
        continueAfterLogin(scheduled);
        assertNoLinkedRecords(true);

        Long human = chat.send(dad, conversation.id(), "주문을 확인해 줘", "dad").executionId();
        assertNoLinkedRecords(false);
        continueAfterLogin(human);
        assertNoLinkedRecords(false);

        stub().willReturn(result("run", "failed", null));
        assertThatThrownBy(this::scheduledTurn).isInstanceOf(ApiException.class);
        retry();
        assertNoLinkedRecords(true);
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
    @DisplayName("사람이 맡긴 일이 중간에 질문을 올렸어도 그 결과를 전하는 답과 다시 전하는 답은 이어서 할 일 절을 받고, 예약 작업이라는 설명과 이어서 할 일을 진행하라는 문장을 받지 않는다")
    void promotedHumanWorkResultGetsSection() {
        promotedTwice(false);

        List<HermesRunCommand> sent = stub().received();
        assertThat(sent).as("첫 전달과 다시 전달").hasSize(2);
        assertThat(sent).allSatisfy(command -> assertThat(command.instructions())
            .contains(LINKED_SECTION, SECTION, HABIT, TurnIntent.FULL_ANSWER_RULE)
            .doesNotContain(TurnIntent.OWN_RESULT_RULE, "이어서 할 일이 있으면 진행한다")
            .as("기억을 쓰지 못하는 답이라 기억 절은 없다").doesNotContain("# 기억\n\n"));
        assertThat(sent.getLast().instructions()).contains("이 결과 때문에 일을 새로 맡기거나 같은 도구를 다시 부르지 않는다");
    }


    @Test
    @DisplayName("예약 작업이 맡긴 일이 중간에 질문을 올렸으면 그 결과를 전하는 답과 다시 전하는 답은 이어서 할 일 절을 받지 않고 그 일의 결과만 전하라는 지시를 받는다")
    void promotedScheduledWorkResultHidesSection() {
        promotedTwice(true);

        List<HermesRunCommand> sent = stub().received();
        assertThat(sent).as("첫 전달과 다시 전달").hasSize(2);
        assertThat(sent).allSatisfy(command -> assertThat(command.instructions())
            .contains(TurnIntent.OWN_RESULT_RULE, TurnIntent.SETTLED_CHOICE_RULE, UnattendedInstructions.NO_LINKED_RECORDS)
            .doesNotContain(LINKED_SECTION, SECTION, HABIT, TurnIntent.FULL_ANSWER_RULE));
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
    @DisplayName("이어 간 예약 작업이 맡긴 일의 결과를 전하는 답은 보기만 하고, 사용자가 단추로 다시 전해도 같다")
    void delegationResultKeepsViewOnlyWhenUserRetries() {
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
            .as("첫 전달과 다시 전달").containsExactly(true, true);
        assertThat(latest().viewOnly()).as("다시 전한 실행 줄에 적힌 값").isTrue();
    }


    @Test
    @DisplayName("예약 지시를 사용자가 다시 시도한 답은 바깥 서비스를 보기만 하고, 사람이 보낸 질문을 다시 시도한 답은 기준을 받지 않는다")
    void retriedScheduleIsViewOnly() {
        stub().willReturn(result("run", "failed", null));
        assertThatThrownBy(this::scheduledTurn).isInstanceOf(ApiException.class);
        retry();
        assertViewOnly(true);

        stub().willReturn(result("run", "failed", null));
        assertThatThrownBy(() -> chat.send(dad, conversation.id(), "주문을 확인해 줘", "dad")).isInstanceOf(ApiException.class);
        retry();
        assertViewOnly(false);
    }


    @Test
    @DisplayName("실행을 만들기 전에 끊긴 예약 지시도 다시 시도하면 보기만 하고, 같은 때에 끊긴 사람의 질문은 기준을 받지 않는다")
    void retryBeforeAnyExecutionTellsScheduleFromPerson() {
        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "메모를 정리해 줘", Instant.now())
            .withSentParts(SentParts.ofSchedule("메모를 정리해 줘", Instant.now())));
        retry();
        assertViewOnly(true);

        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "메모를 정리해 줘", Instant.now()));
        retry();
        assertViewOnly(false);
    }


    @Test
    @DisplayName("예약 작업이 띄운 카드를 그만둔 뒤의 마무리 답은 바깥 서비스를 보기만 하고, 사람 대화의 카드였으면 기준을 받지 않는다")
    void stopReplyKeepsViewOnly() {
        stub().willReturn(result("run", "completed", "로그인해 주세요"));

        stopReply(scheduledTurn());
        assertViewOnly(true);

        stopReply(chat.send(dad, conversation.id(), "주문을 확인해 줘", "dad").executionId());
        assertViewOnly(false);
    }


    @Test
    @DisplayName("예약 작업이 띄운 카드의 \"다 했어요\" 로 이어 간 답은 보기만 하고 다시 시도해도 같으며, 사람 대화의 카드였으면 둘 다 기준을 받지 않는다")
    void cardTextKeepsViewOnly() {
        stub().willReturn(result("run", "completed", "그림 글자를 넣어 주세요"));
        Long scheduled = scheduledTurn();
        Long human = chat.send(dad, conversation.id(), "주문을 확인해 줘", "dad").executionId();

        cardDone(scheduled);
        assertViewOnly(true);
        retry();
        assertViewOnly(true);

        cardDone(human);
        assertViewOnly(false);
        retry();
        assertViewOnly(false);
    }


    @Test
    @DisplayName("카드 글이 어느 실행의 것인지 모르거나, 화면이 다른 사람이나 다른 대화의 실행 번호를 보내면 보기만 한다")
    void unverifiedCardTextIsViewOnly() {
        AppUser stranger = users.save(AppUser.of("mom@example.com", "mom", 1L, UserRole.MEMBER));
        Conversation elsewhere = conversations.save(Conversation.startedForRoom(dad.id(), "다른 대화", chief.id(), Instant.now()));
        Long others = executions.save(execution(chief).userId(stranger.id()).viewOnly(false).build()).id();
        Long moved = executions.save(execution(chief).conversationId(elsewhere.id()).viewOnly(false).build()).id();

        for (Long origin : Arrays.asList(null, others, moved)) {
            cardDone(origin);
            assertViewOnly(true);
        }
    }


    @Test
    @DisplayName("여러 글이 합쳐지면 사람이 쓴 글이나 사람 대화의 카드가 함께 있어도, 예약 작업의 카드가 하나라도 있으면 보기만 한다")
    void mergedTextsAreViewOnlyWhenAnyIs() {
        stub().willReturn(result("run", "completed", "그림 글자를 넣어 주세요"));
        Long scheduled = scheduledTurn();
        Long human = chat.send(dad, conversation.id(), "주문을 확인해 줘", "dad").executionId();

        merged(human, scheduled);
        assertViewOnly(true);

        merged(human, human);
        assertViewOnly(false);
    }


    @Test
    @DisplayName("예약 작업의 답은 발화 번호를 적고 로그인 뒤 이어 가는 답이 물려받으며, 맡긴 하위 실행과 그만둔 뒤의 마무리 답, 다시 시도, 사람 대화는 비운다")
    void scheduledRunIdFollowsAnswersOnly() {
        stub().willReturn(result("run", "completed", "로그인해 주세요"));
        Long scheduled = scheduledTurn(41L);
        assertThat(latest().scheduledRunId()).as("예약 작업의 답").isEqualTo(41L);
        assertThat(lastInstructions()).as("열린 도구가 없으면 지금 글 그대로다").contains(UnattendedInstructions.SECTION)
            .doesNotContain("이 예약 작업에서 부를 수 있는 쓰기");
        Long next = continueAfterLogin(scheduled);
        assertThat(latest().scheduledRunId()).as("로그인 뒤 이어 가는 답").isEqualTo(41L);
        continueAfterLogin(next);
        assertThat(latest().scheduledRunId()).as("한 번 더 이어 가는 답").isEqualTo(41L);

        stopReply(scheduled);
        assertThat(latest().scheduledRunId()).as("그만둔 뒤의 마무리 답").isNull();
        scheduledTurn();
        assertThat(latest().scheduledRunId()).as("발화 없이 연 예약 turn").isNull();
        continueAfterLogin(chat.send(dad, conversation.id(), "주문을 확인해 줘", "dad").executionId());
        assertThat(latest().scheduledRunId()).as("사람 대화").isNull();
    }


    @Test
    @DisplayName("예약 작업이 맡긴 일의 결과를 전하는 답은 하위 실행이 아니라 트리 루트의 발화 번호를 물려받고, 사용자가 단추로 다시 전해도 같다")
    void deliveryInheritsRunFromTreeRoot() {
        AgentExecution origin = executions.save(execution(chief).fromUnattendedWork(true).viewOnly(true).scheduledRunId(41L).build());
        AgentExecution child = delegatedFromSchedule(origin);
        assertThat(child.scheduledRunId()).as("맡긴 하위 실행").isNull();

        deliverTwice(child);

        assertThat(deliveryAnswers(origin, child)).extracting(AgentExecution::scheduledRunId).containsExactly(41L, 41L);
    }


    @Test
    @DisplayName("Hermes 하위 작업의 결과를 전하는 답도 맡긴 예약 작업의 발화 번호를 물려받는다")
    void nativeDeliveryInheritsRun() {
        AgentExecution origin = executions.save(execution(chief).fromUnattendedWork(true).viewOnly(true).scheduledRunId(41L).build());

        nativeTwice(origin);

        assertThat(deliveryAnswers(origin)).extracting(AgentExecution::scheduledRunId).containsExactly(41L, 41L);
    }


    @Test
    @DisplayName("다른 발화나 사람 대화의 결과가 함께 섞인 답은 발화 번호를 비워 읽기만 한다")
    void mixedDeliveryHasNoRun() {
        AgentExecution first = executions.save(execution(chief).fromUnattendedWork(true).viewOnly(true).scheduledRunId(41L).build());
        AgentExecution second = executions.save(execution(chief).fromUnattendedWork(true).viewOnly(true).scheduledRunId(42L).build());
        AgentExecution firstChild = delegatedFromSchedule(first);
        AgentExecution secondChild = delegatedFromSchedule(second);

        deliverTwice(firstChild);

        assertThat(deliveryAnswers(first, second, firstChild, secondChild)).hasSize(2).allSatisfy(answer -> {
            assertThat(answer.scheduledRunId()).isNull();
            assertThat(answer.viewOnly()).isTrue();
        });
    }


    /** 예약 작업이 맡겨 끝난 하위 실행이다. 보기만 하는 표시를 물려받고 발화 번호는 비어 있다. */
    private AgentExecution delegatedFromSchedule(AgentExecution origin) {
        AgentExecution child = execution(worker)
            .parentExecutionId(origin.id())
            .rootExecutionId(origin.treeRootId())
            .delegationKey(UUID.randomUUID().toString())
            .fromUnattendedWork(true)
            .viewOnly(true)
            .build();
        child.recordOutput("조사 결과");
        return executions.save(child);
    }


    /** 이 검사가 만든 실행을 뺀, 결과를 전한 답의 실행이다. */
    private List<AgentExecution> deliveryAnswers(AgentExecution... made) {
        List<Long> known = Stream.concat(Stream.of(root), Stream.of(made)).map(AgentExecution::id).toList();
        return executions.findAll().stream().filter(execution -> !known.contains(execution.id())).toList();
    }


    private Long scheduledTurn(Long runId) {
        TurnHandle handle = turns.open(dad.id(), conversation.id());
        try {
            return chat.runScheduledTurn(dad, conversation.id(), handle, "오늘 할 일을 정리해 줘",
                new TurnIntent.Scheduled("예약 작업", null, null, true, false, runId), event -> {
                }).executionId();
        } finally {
            turns.close(handle);
        }
    }


    /** 답이 도는 동안 사람이 쓴 글과 카드 글 둘을 쌓아, 그 답이 끝난 뒤 한 번에 보낸다. */
    private void merged(Long first, Long second) {
        PendingMessages queue = PendingMessages.EMPTY.append("영수증도 보여 줘", Instant.now())
            .append("다 했어요", Instant.now(), null, null, PlanEdit.NONE, TextSource.CARD, first, false)
            .append("이것도 다 했어요", Instant.now(), null, null, PlanEdit.NONE, TextSource.CARD, second, false);
        stub().willReturn(result("run", "failed", null));
        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), queue.questionText(), Instant.now()).withSentParts(queue.questionParts()));
        retry();
    }


    /** 카드 글을 바로 보낸다. 다시 시도할 수 있게 그 답은 실패로 끝낸다. */
    private void cardDone(Long originExecutionId) {
        stub().willReturn(result("run", "failed", null));
        assertThatThrownBy(() -> chat.stream(dad, conversation.id(), "다 했어요", null, List.of(), null, null, PlanEdit.NONE, TextSource.CARD,
            originExecutionId, event -> {
            })).isInstanceOf(ApiException.class);
    }


    private void stopReply(Long originExecutionId) {
        assertThat(chat.runStopReply(dad, conversation.id(), null, "[가게] 그만할게요", originExecutionId, event -> {
        })).as("마무리 답을 돌렸는지").isTrue();
    }


    /** 마지막으로 보낸 지시문에 보기만 하는 기준이 드는지와, 그 실행 줄에 적힌 값이 같은지 본다. */
    private void assertViewOnly(boolean expected) {
        assertThat(lastInstructions().contains(UnattendedInstructions.SECTION)).as("지시문에 보기만 하는 기준이 드는지").isEqualTo(expected);
        assertThat(latest().viewOnly()).as("실행 줄에 적힌 값").isEqualTo(expected);
    }


    private void assertNoLinkedRecords(boolean expected) {
        assertThat(lastInstructions().contains(UnattendedInstructions.NO_LINKED_RECORDS)).as("시키지 않은 맞추기를 하지 말라는 글").isEqualTo(expected);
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


    /** 질문을 올려 따로 돈 일의 결과를 실패로 끝내고 한 번 다시 전한다. 기억을 읽기만 하는 답이 된다. */
    private void promotedTwice(boolean fromUnattendedWork) {
        testResults.offer(conversation.id(),
            new AutoTurnResult(UUID.randomUUID().toString(), null, "질문 답에 맞춰 조사했다", null, false, null, true, fromUnattendedWork, false, false, null));
        deliverTwice(delegated(root, fromUnattendedWork));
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
        assertThat(sent).as("이어서 할 일 절").extracting(command -> command.instructions().contains(SECTION)).containsExactly(first, retried);
        assertThat(sent).as("딸린 기록 맞추기 절").extracting(command -> command.instructions().contains(LINKED_SECTION)).containsExactly(first, retried);
        assertThat(sent).as("시키지 않은 맞추기를 하지 말라는 글")
            .extracting(command -> command.instructions().contains(UnattendedInstructions.NO_LINKED_RECORDS)).containsExactly(!first, !retried);
        assertThat(sent).allSatisfy(command -> assertThat(command.instructions()).contains(OTHER));
        assertThat(latest().startedFromUnattendedWork(executions::findById)).isEqualTo(!retried);
    }


    /** 마지막으로 보낸 지시문에 습관 문서가 드는지와, 그 실행 줄에 적힌 값이 같은 판정인지 본다. */
    private void assertHabit(boolean seen) {
        assertThat(lastInstructions().contains(HABIT)).as("지시문에 습관 문서가 드는지").isEqualTo(seen);
        assertThat(lastInstructions().contains(SECTION)).as("지시문에 이어서 할 일 절이 드는지").isEqualTo(seen);
        assertThat(lastInstructions().contains(LINKED_SECTION)).as("지시문에 딸린 기록 맞추기 절이 드는지").isEqualTo(seen);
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
