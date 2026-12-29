package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.nextturn.application.NextTurnDispatcher;
import com.bifos.assistant.chat.nextturn.application.SteerLedger;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.nextturn.application.SkillDelegationQuestions;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.turn.application.ContinuedRuns;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.connection.application.dto.ConnectorInstallSettled;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.ready.application.ReadyContinuations;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectionResumeStatus;
import com.bifos.assistant.mcp.tool.connector.application.port.ConnectionResumes;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;

/**
 * 대화에서 플러그인을 연결한 뒤 쓸 준비가 끝나면 앞서 부탁한 일을 한 번만 이어 가는지 실제 DB 로 본다
 * (docs/features/connectors/chat-service-connection/design.md 의 「준비를 기다렸다가 이어 가기」).
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation.max-running-subtasks=3"})
class ReadyContinuationFlowTest extends SubtaskTestSupport {

    private static final String PLUGIN = "subtask-notes";
    private static final String WAITING = "연결됐어요. 준비가 끝나면 이어서 할게요.";
    /** 이어 가는 글에만 있는 머리다. */
    private static final String REQUESTS = "[사용자가 쓴 글, 보낸 순서]";
    private static final String FAILED = "검사용 메모 연결은 끝났지만 쓸 준비를 마치지 못했어요. 외부 서비스 연결에서 다시 확인한 뒤 말씀해 주세요.";

    @Autowired
    HandoffButtons buttons;

    @Autowired
    ReadyContinuations continuations;

    @Autowired
    ConnectionResumes resumes;

    @Autowired
    PendingMessageStore pendingRows;

    @Autowired
    SteerLedger ledger;

    @Autowired
    NextTurnDispatcher dispatcher;

    @Autowired
    AutowireCapableBeanFactory beans;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    TurnCancellation turns;

    @Autowired
    SkillDelegationQuestions delegationQuestions;

    @Autowired
    DeployIntake intake;

    @Autowired
    HermesRunEventStream eventStream;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;


    @Test
    @DisplayName("준비 중에 연결 카드를 마치면 실행을 열지 않고 준비가 끝나면 이어서 하겠다는 알림 줄만 남긴다. 기다리는 동안 도는 실행이 없어 껐다 켜기를 막지 않는다")
    void waitsWithoutExecution() throws Exception {
        AgentExecution origin = originTurn();
        preparingPlugin();
        long before = executions.count();

        UUID card = finishedCard(origin);

        assertThat(outcomeOf(card)).isEqualTo("AWAITING_READY");
        assertThat(notices(origin)).containsExactly(WAITING);
        continuations.checkAll();
        idle();
        assertThat(outcomeOf(card)).as("아직 준비 중이면 확인해도 그대로 기다린다").isEqualTo("AWAITING_READY");
        assertThat(executions.count()).as("새 실행이 없다").isEqualTo(before);
        assertThat(executions.findAll()).noneMatch(run -> run.status().name().equals("RUNNING"));
    }


    @Test
    @DisplayName("준비가 끝났다는 사건이 오면 사용자가 글을 쓰지 않아도 사용자가 쓴 글을 다시 읽는 답을 한 번 시작한다. 연결만 부탁한 말이어도 할 일은 비서가 정한다")
    void continuesOnceWhenReady() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);

        change(binding, found -> found.ready(Instant.now()));
        events.publishEvent(new ConnectorInstallSettled(dad.id()));
        idle();
        continuations.checkAll();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(resumed()).singleElement()
            .satisfies(command -> assertThat(command.input()).contains("사용자가 쓴 글을 다시 읽고", REQUESTS + "\n1. 맡길 일을 정한다"));
        assertThat(messages.findByConversationIdOrderByIdAsc(origin.conversationId()).stream().filter(line -> line.role() == MessageRole.USER))
            .as("서버가 사용자 메시지를 만들지 않는다").hasSize(1);
    }


    @Test
    @DisplayName("서버가 다시 떠 준비 끝 사건을 놓쳐도 예약 확인이 기다리던 카드를 찾아 이어 간다")
    void scheduledCheckFindsMissedSettle() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        change(binding, found -> found.ready(Instant.now()));

        continuations.runScheduled();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(resumed()).hasSize(1);
    }


    @Test
    @DisplayName("카드 닫기와 준비 끝이 겹쳐도 놓치지 않고 한 번만 이어 간다")
    void closingRacesWithReady() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = insertConnection(origin.id(), origin.conversationId());

        CompletableFuture<Void> ready = CompletableFuture.runAsync(() -> {
            change(binding, found -> found.ready(Instant.now()));
            events.publishEvent(new ConnectorInstallSettled(dad.id()));
        });
        buttons.close(dad, origin.conversationId(), card, HandoffCloseOutcome.DONE);
        ready.join();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(resumed()).hasSize(1);
    }


    @Test
    @DisplayName("준비 끝 사건과 예약 확인이 함께 와도 한 번만 이어 간다")
    void settleRacesWithScheduledCheck() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        change(binding, found -> found.ready(Instant.now()));

        CompletableFuture.allOf(
            CompletableFuture.runAsync(() -> events.publishEvent(new ConnectorInstallSettled(dad.id()))),
            CompletableFuture.runAsync(continuations::checkAll),
            CompletableFuture.runAsync(continuations::checkAll)).join();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(resumed()).hasSize(1);
    }


    @Test
    @DisplayName("준비가 실패하면 이어 가지 않고 실패했다는 것과 다시 확인할 곳을 한 번만 알린다")
    void failedPreparationTellsWhatToDo() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        change(binding, found -> found.markApplyFailed(Instant.now()));

        continuations.checkAll();
        continuations.checkAll();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("UNAVAILABLE");
        assertThat(notices(origin)).containsExactly(WAITING, FAILED);
        assertThat(resumed()).isEmpty();
    }


    @Test
    @DisplayName("기다리는 동안 다른 글을 보내면 그 글에 답하는 비서에게 기다리던 일과 준비 상태를 알리고, 준비가 끝나도 서버가 저절로 이어 가지 않는다")
    void anotherMessageReplacesWaiting() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);

        chat.send(dad, origin.conversationId(), "오늘 날씨 알려 줘", CHIEF);

        assertThat(stub().received().getLast().input()).contains("# 연결 준비를 기다리던 일", "검사용 메모: 아직 준비 중이라 쓸 수 없다", "오늘 날씨 알려 줘");
        assertThat(outcomeOf(card)).as("비서가 안내받으면 바로 끝난다").isEqualTo("MOVED_ON");
        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        idle();
        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
        assertThat(resumed()).isEmpty();

        chat.send(dad, origin.conversationId(), "내일은?", CHIEF);
        assertThat(stub().received().getLast().input()).as("한 번 알린 일은 다시 알리지 않는다").doesNotContain("# 연결 준비를 기다리던 일");
    }


    @Test
    @DisplayName("준비 중에 온 글을 비서가 이어 달라는 뜻으로 정하면, 그 답이 끝난 뒤 다시 기다렸다가 준비가 끝나면 한 번만 이어 간다")
    void decidedMessageResumesOnceWhenReady() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);

        sendDeciding(origin, "그대로 이어서 해 줘", () -> {
            assertThat(decide(origin, true)).isEqualTo(ConnectionResumeStatus.WILL_RESUME);
            continuations.checkAll();
            assertThat(outcomeOf(card)).as("답이 도는 동안은 다시 기다리지 않는다").isEqualTo("MOVED_ON");
        });

        assertThat(stub().received().getLast().input()).contains("(connector_id " + PLUGIN + ")", "그대로 이어서 해 줘");
        assertThat(outcomeOf(card)).isEqualTo("AWAITING_READY");
        continuations.checkAll();
        idle();
        assertThat(resumed()).as("아직 준비 중이다").isEmpty();

        change(binding, found -> found.ready(Instant.now()));
        CompletableFuture.allOf(
            CompletableFuture.runAsync(() -> events.publishEvent(new ConnectorInstallSettled(dad.id()))),
            CompletableFuture.runAsync(continuations::checkAll)).join();
        idle();
        continuations.checkAll();
        idle();
        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(resumed()).hasSize(1);
        assertThat(notices(origin)).as("다시 말해 달라는 줄을 남기지 않는다").containsExactly(WAITING);
    }


    @Test
    @DisplayName("이어 가기로 정한 뒤 준비가 실패하면 이어 가지 않고 까닭을 한 번만 알린다")
    void decidedMessageTellsFailedPreparation() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        sendDeciding(origin, "그대로 이어서 해 줘", () -> decide(origin, true));

        change(binding, found -> found.markApplyFailed(Instant.now()));
        continuations.checkAll();
        continuations.checkAll();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("UNAVAILABLE");
        assertThat(notices(origin)).containsExactly(WAITING, FAILED);
        assertThat(resumed()).isEmpty();
    }


    @Test
    @DisplayName("이어 가기로 정한 뒤 그만두라고 하면 비서가 다시 안내받으며 기다림이 끝나고, 준비가 끝나도 이어 가지 않는다")
    void stopAfterDecisionEndsWaiting() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        sendDeciding(origin, "그대로 이어서 해 줘", () -> decide(origin, true));

        chat.send(dad, origin.conversationId(), "아니 됐어", CHIEF);

        assertThat(stub().received().getLast().input()).contains("# 연결 준비를 기다리던 일", "아니 됐어");
        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        idle();
        assertThat(resumed()).isEmpty();
    }


    @Test
    @DisplayName("이어 가기로 정한 답이 먼저 끝나 중지 글이 비서에게 가지 못해도, 준비가 끝난 뒤 이어 가지 않는다")
    void lateStopIsNotOvertaken() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        Long[] root = new Long[1];
        sendDeciding(origin, "그대로 이어서 해 줘", () -> {
            root[0] = latest(origin);
            decide(origin, true);
            // 답이 끝나기 직전에 온 글을 모델이 순수한 중지로 판단했지만 아직 멈추지 못했다
            judged(origin, "아니 됐어", PendingJudgment.STOPPING, root[0]);
        });
        assertThat(messages.findByConversationIdOrderByIdAsc(origin.conversationId())).filteredOn(line -> line.steerState() == SteerState.ALREADY_DONE)
            .extracting(ChatMessage::content).containsExactly("아니 됐어");
        assertThat(outcomeOf(card)).isEqualTo("AWAITING_READY");

        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        idle();
        continuations.checkAll();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
        assertThat(resumed()).isEmpty();
        assertThat(notices(origin)).as("사용자가 그만둔 것은 따로 알리지 않는다").containsExactly(WAITING);
    }


    @Test
    @DisplayName("답에 끼우지 못해 넘어온 사용자 글과 카드 단추의 글이 함께 연 답을 늦게 멈춰도, 준비가 끝난 뒤 이어 가지 않는다")
    void lateStopOfCarriedMessageIsNotOvertaken() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        ChatMessage missed = messages.save(ChatMessage.fromSteer(
            origin.conversationId(), dad.id(), "그대로 이어서 해 줘", origin.id(), SteerState.NOT_DELIVERED, null, Instant.now()));
        pendingRows.change(origin.conversationId(), queue -> new PendingMessages(false, List.of(
            new PendingMessage(1L, missed.content(), Instant.now(), missed.id(), false),
            new PendingMessage(2L, "다시 시도해 줘", Instant.now()).withSource(TextSource.BUTTON, origin.id()))));
        stopLate(origin, () -> {
            assertThat(decide(origin, true)).isEqualTo(ConnectionResumeStatus.WILL_RESUME);
        }, () -> dispatcher.tryNext(origin.conversationId()));
        assertThat(outcomeOf(card)).isEqualTo("AWAITING_READY");

        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
        assertThat(resumed()).isEmpty();
    }


    @Test
    @DisplayName("기다리던 일을 안내받지 않은 다른 로그인 카드의 이어 가기를 늦게 멈춘 것은, 준비가 끝난 뒤 이어 가는 것을 막지 않는다")
    void lateStopOfOtherLoginKeepsWaiting() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        stopLate(origin, () -> {
        }, () -> {
            TurnHandle handle = turns.open(dad.id(), origin.conversationId());
            try {
                chat.runContinuation(dad, origin.conversationId(), handle, "로그인을 마쳤다", origin.id(), event -> {
                });
            } finally {
                turns.close(handle);
            }
        });
        assertThat(stub().received().getLast().input()).as("안내받지 않은 답이다").doesNotContain("# 연결 준비를 기다리던 일");

        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(resumed()).singleElement().satisfies(command -> assertThat(command.input()).as("다른 답을 멈추려던 글이라고 알린다")
            .contains(ContinuedRuns.OTHER_STOP + " 아니 됐어"));
    }


    @Test
    @DisplayName("판단을 기다리는 글이 있으면 이어 가지 않고 두었다가, 중지로 판단되면 끝낸다")
    void judgingMessageIsNotOvertaken() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        Long[] root = new Long[1];
        sendDeciding(origin, "그대로 이어서 해 줘", () -> {
            root[0] = latest(origin);
            decide(origin, true);
            judged(origin, "아니 됐어", PendingJudgment.JUDGING, root[0]);
        });
        change(binding, found -> found.ready(Instant.now()));

        continuations.checkAll();
        idle();
        assertThat(outcomeOf(card)).as("아직 무슨 글인지 모른다").isEqualTo("AWAITING_READY");
        assertThat(resumed()).isEmpty();

        PendingMessage item = pendingRows.read(origin.conversationId()).items().getFirst();
        ledger.recordUnsent(conversations.findById(origin.conversationId()).orElseThrow(), item.id(), item.content(), dad.id(), root[0], queue -> SteerState.ALREADY_DONE);
        continuations.checkAll();
        idle();
        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
        assertThat(resumed()).isEmpty();
    }


    @Test
    @DisplayName("동시 실행 자리가 없어 멈춰 둔 대기 글을 앞질러 이어 가지 않는다. 그 글을 보내면 비서가 기다리던 일과 함께 받아 다시 정한다")
    void heldMessageIsNotOvertaken() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        sendDeciding(origin, "그대로 이어서 해 줘", () -> decide(origin, true));
        queued(origin, "아니 됐어", true);
        change(binding, found -> found.ready(Instant.now()));

        continuations.checkAll();
        idle();
        assertThat(outcomeOf(card)).isEqualTo("AWAITING_READY");
        assertThat(resumed()).isEmpty();

        pendingRows.hold(origin.conversationId(), false);
        dispatcher.tryNext(origin.conversationId());
        idle();
        assertThat(stub().received().getLast().input()).contains("# 연결 준비를 기다리던 일", "아니 됐어");
        continuations.checkAll();
        idle();
        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
        assertThat(resumed()).isEmpty();
    }


    @Test
    @DisplayName("보낼 수 있는 대기 글이 있으면 이어 가지 않고 그 글의 차례를 먼저 연다")
    void queuedMessageGoesFirst() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        sendDeciding(origin, "그대로 이어서 해 줘", () -> decide(origin, true));
        queued(origin, "아니 됐어", false);
        change(binding, found -> found.ready(Instant.now()));

        continuations.checkAll();
        idle();

        assertThat(stub().received().getLast().input()).contains("# 연결 준비를 기다리던 일", "아니 됐어");
        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
        assertThat(resumed()).isEmpty();
    }


    @Test
    @DisplayName("답을 받지 못한 마지막 글인지 보는 확인은 대기 글을 세지 않고, 대기 글 확인은 멈춘 글과 판단 중인 글도 센다")
    void pendingIsNotUnanswered() throws Exception {
        AgentExecution origin = originTurn();
        Long room = origin.conversationId();
        assertThat(chat.unanswered(room)).isFalse();
        assertThat(chat.hasPendingMessages(room)).isFalse();

        queued(origin, "아니 됐어", true);
        assertThat(chat.unanswered(room)).as("멈춘 대기 글").isFalse();
        assertThat(chat.hasPendingMessages(room)).as("멈춘 대기 글").isTrue();

        judged(origin, "아니 됐어", PendingJudgment.JUDGING, origin.id());
        assertThat(chat.unanswered(room)).as("판단 중인 글").isFalse();
        assertThat(chat.hasPendingMessages(room)).as("판단 중인 글").isTrue();

        pendingRows.clear(room);
        messages.save(ChatMessage.fromUser(room, dad.id(), "답을 받지 못한 글", Instant.now()));
        assertThat(chat.unanswered(room)).isTrue();
        assertThat(chat.hasPendingMessages(room)).isFalse();
    }


    @Test
    @DisplayName("이어 가는 비서는 카드를 닫은 뒤에 바뀐 조건까지 보낸 순서로 받는다")
    void changedConditionIsPassed() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        sendDeciding(origin, "이어서 하되 지난달 것만", () -> decide(origin, true));

        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(resumed()).singleElement()
            .satisfies(command -> assertThat(command.input()).contains(REQUESTS + "\n1. 맡길 일을 정한다\n2. 이어서 하되 지난달 것만"));
    }


    @Test
    @DisplayName("다시 건 기다림은 서버가 다시 떠도 DB 의 줄만으로 한 번만 이어 간다")
    void decidedWaitingSurvivesRestart() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        sendDeciding(origin, "그대로 이어서 해 줘", () -> decide(origin, true));
        change(binding, found -> found.ready(Instant.now()));

        // 다시 뜬 서버처럼 메모리를 이어받지 않은 새 객체가 준비 끝 사건 없이 예약 확인을 돈다
        ReadyContinuations restarted = beans.createBean(ReadyContinuations.class);
        restarted.runScheduled();
        idle();
        beans.createBean(ReadyContinuations.class).runScheduled();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(resumed()).hasSize(1);
    }


    @Test
    @DisplayName("이어 가기로 정한 답을 사용자가 멈추면 다시 기다리지 않는다")
    void stoppedAnswerDropsDecision() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);

        sendDeciding(origin, "그대로 이어서 해 줘", () -> {
            decide(origin, true);
            chat.stop(dad, latest(origin));
        });

        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        idle();
        assertThat(resumed()).isEmpty();
    }


    @Test
    @DisplayName("기다리는 동안 보낸 글이 비서에게 넘어가기 전에 실패하면 준비가 끝나도 이어 가지 않고, 다시 시도한 답이 그 글과 기다리던 일을 함께 받는다")
    void failedAnswerKeepsWaitingUntilRetryIsTold() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        failBeforeHandover(origin, "아까 부탁한 일은 하지 마");
        answerByMarks();
        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        idle();
        assertThat(outcomeOf(card)).as("답을 받지 못한 글이 마지막 줄이다").isEqualTo("AWAITING_READY");
        assertThat(resumed()).isEmpty();

        chat.retryQuestion(dad, origin.conversationId(), event -> {
        });

        assertThat(stub().received().getLast().input()).contains("# 연결 준비를 기다리던 일", "아까 부탁한 일은 하지 마");
        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
        continuations.checkAll();
        idle();
        assertThat(resumed()).isEmpty();
    }


    @Test
    @DisplayName("답을 받지 못한 글이 남은 채 30분이 지나면 저절로 실행하지 않고 필요하면 다시 말해 달라는 줄만 한 번 남긴다. 그 글 뒤에 다른 알림 줄이 끼어도 같다")
    void unansweredMessageEndsWaitingAfterLimit() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        failBeforeHandover(origin, "아까 부탁한 일은 하지 마");
        answerByMarks();
        messages.save(ChatMessage.fromSystem(origin.conversationId(), "다른 알림", Instant.now()));
        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        idle();
        assertThat(outcomeOf(card)).as("알림 줄은 그 글의 답이 아니다").isEqualTo("AWAITING_READY");
        jdbc.update("UPDATE connector_action SET handoff_closed_at = ? WHERE public_id = ?", Timestamp.from(Instant.now().minus(Duration.ofMinutes(31))), bytes(card));

        continuations.checkAll();
        continuations.checkAll();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
        assertThat(notices(origin)).containsExactly(WAITING, "다른 알림", "검사용 메모 연결이 끝나 이제 쓸 수 있어요. 앞서 부탁한 일은 저절로 이어서 하지 않았으니, 필요하면 다시 말씀해 주세요.");
        assertThat(resumed()).isEmpty();
    }


    @Test
    @DisplayName("기다리던 일을 안내받은 답을 도중에 멈추면 기다림이 끝나고, 준비가 끝나도 같은 일을 다시 시작하지 않는다")
    void stoppedAnswerEndsWaiting() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        stub().beforeAwait(() -> chat.stop(dad, executions.findFirstByConversationIdOrderByIdDesc(origin.conversationId()).orElseThrow().id()));

        chat.send(dad, origin.conversationId(), "준비됐으면 해 줘", CHIEF);
        stub().beforeAwait(() -> {
        });

        assertThat(executions.findFirstByConversationIdOrderByIdDesc(origin.conversationId()).orElseThrow().status().name()).isEqualTo("CANCELLED");
        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        idle();
        assertThat(resumed()).isEmpty();
        assertThat(notices(origin)).as("사용자가 멈춘 것은 따로 알리지 않는다").containsExactly(WAITING);
    }


    @Test
    @DisplayName("기다리던 일을 안내받은 답이 도구를 쓴 뒤 실패하면 기다림을 끝내고 저절로 이어서 하지 않는다고 한 번 알린다")
    void failedAnswerAfterToolUseEndsWaiting() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        // Hermes 가 입력을 받아 도구를 돌린 뒤에 실패한다
        doAnswer(call -> {
            Consumer<HermesRunEvent> onEvent = call.getArgument(3);
            onEvent.accept(new HermesRunEvent("tool.started", null, "list_notes", null, null, null, null, null, null, null, null, null, null, null));
            return null;
        }).when(eventStream).open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));
        stub().beforeAwait(() -> {
            eventually(() -> usedTool(origin), "도구를 쓴 기록이 남는다");
            stub().willFail(new ApiException(ErrorCode.HERMES_RUN_FAILED, "down"));
        });

        assertThatThrownBy(() -> chat.send(dad, origin.conversationId(), "준비됐으면 해 줘", CHIEF)).isInstanceOf(ApiException.class);
        stub().beforeAwait(() -> {
        });
        answerByMarks();

        assertThat(usedTool(origin)).isTrue();
        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        idle();
        assertThat(resumed()).isEmpty();
        assertThat(notices(origin)).containsExactly(WAITING, "답을 마치지 못했어요. 검사용 메모 연결 뒤에 하려던 일은 저절로 이어서 하지 않으니, 필요하면 다시 말씀해 주세요.");
    }


    @Test
    @DisplayName("기다리는 동안 전문 에이전트에게 스킬을 직접 맡기면 그 답이 올 때까지 두었다가, 답이 온 뒤 이어 간다")
    void directDelegationDoesNotEndWaiting() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        delegationQuestions.ask(dad, origin.conversationId(), "/news 오늘 뉴스 정리", TextSource.PERSON);

        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        idle();
        assertThat(outcomeOf(card)).isEqualTo("AWAITING_READY");
        assertThat(resumed()).isEmpty();
        messages.save(ChatMessage.fromAssistant(origin.conversationId(), "뉴스 정리", null, Instant.now()));
        continuations.checkAll();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(resumed()).hasSize(1);
    }


    @Test
    @DisplayName("기다리는 동안 연결을 끊으면 알림 줄 없이 기다림을 버린다")
    void disconnectedDropsWaiting() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        bindings.deleteAll();
        ConnectorConnection connection = connections.findById(binding.connection().id()).orElseThrow();
        connection.disconnected(Instant.now());
        connections.save(connection);

        continuations.checkAll();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("STOPPED");
        assertThat(notices(origin)).containsExactly(WAITING);
        assertThat(resumed()).isEmpty();
    }


    @Test
    @DisplayName("연결은 됐는데 에이전트에 아직 붙지 않았으면 바로 이어 가지 않고 기다렸다가, 끝내 붙지 않으면 실패를 알린다")
    void unattachedWaitsThenTellsFailure() throws Exception {
        AgentExecution origin = originTurn();
        preparingPlugin();
        bindings.deleteAll();

        UUID card = finishedCard(origin);
        continuations.checkAll();
        idle();
        assertThat(outcomeOf(card)).isEqualTo("AWAITING_READY");
        assertThat(notices(origin)).containsExactly(WAITING);

        // 카드를 닫은 지 한도가 지난 것으로 만든다. 부탁한 글은 그보다 앞에 둔다
        jdbc.update("UPDATE chat_message SET created_at = ? WHERE conversation_id = ?", Timestamp.from(Instant.now().minus(Duration.ofMinutes(40))), origin.conversationId());
        jdbc.update("UPDATE connector_action SET handoff_closed_at = ? WHERE public_id = ?", Timestamp.from(Instant.now().minus(Duration.ofMinutes(31))), bytes(card));
        continuations.checkAll();
        idle();
        assertThat(outcomeOf(card)).isEqualTo("UNAVAILABLE");
        assertThat(notices(origin)).containsExactly(WAITING, FAILED);
        assertThat(resumed()).isEmpty();
    }


    @Test
    @DisplayName("기다리는 동안 예약 작업의 지시나 상품 고르기 카드의 글이 사용자 메시지로 남아도 다른 말을 한 것으로 보지 않고 이어 간다")
    void serverWrittenMessagesDoNotEndWaiting() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        Instant now = Instant.now();
        messages.save(ChatMessage.fromUser(origin.conversationId(), dad.id(), "매일 뉴스 요약", now).withSentParts(SentParts.ofSchedule("매일 뉴스 요약", now)));
        messages.save(ChatMessage.fromUser(origin.conversationId(), dad.id(), "1번으로 해 줘", now).withSentParts(SentParts.ofServer("1번으로 해 줘", now)));
        messages.save(ChatMessage.fromAssistant(origin.conversationId(), "골랐어요", null, now));

        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(resumed()).singleElement().satisfies(command -> assertThat(command.input()).doesNotContain("매일 뉴스 요약", "1번으로 해 줘"));
    }


    @Test
    @DisplayName("카드가 열린 뒤 마치기 전에 할 일을 말했으면 이어 가는 비서가 처음 글과 그 글을 차례대로 받는다")
    void requestAddedBeforeClosingIsPassed() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = insertConnection(origin.id(), origin.conversationId());
        chat.send(dad, origin.conversationId(), "이번 주 청구서 찾아 줘", CHIEF);
        buttons.close(dad, origin.conversationId(), card, HandoffCloseOutcome.DONE);

        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(resumed()).singleElement()
            .satisfies(command -> assertThat(command.input()).contains(REQUESTS + "\n1. 맡길 일을 정한다\n2. 이번 주 청구서 찾아 줘"));
    }


    @Test
    @DisplayName("사용자의 동시 실행 자리가 모두 찼으면 기다림으로 두었다가 자리가 나면 이어 간다")
    void fullUserSlotsKeepWaiting() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        change(binding, found -> found.ready(Instant.now()));

        List<TurnHandle> others = LongStream.range(1, 6).mapToObj(offset -> turns.open(dad.id(), -offset)).toList();
        try {
            continuations.checkAll();
            assertThat(outcomeOf(card)).isEqualTo("AWAITING_READY");
        } finally {
            others.forEach(turns::close);
        }
        continuations.checkAll();
        idle();

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(resumed()).hasSize(1);
    }


    @Test
    @DisplayName("준비가 끝났을 때 대화에 다른 답이 돌거나 배포 중이면 기다림으로 두었다가 다음 확인에 이어 간다")
    void busyOrUpdatingKeepsWaiting() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        UUID card = finishedCard(origin);
        change(binding, found -> found.ready(Instant.now()));

        TurnHandle running = turns.open(dad.id(), origin.conversationId());
        try {
            continuations.checkAll();
            assertThat(outcomeOf(card)).as("다른 답이 도는 동안").isEqualTo("AWAITING_READY");
        } finally {
            turns.close(running);
        }
        Long pauseId = intake.pause(false).pauseId();
        try {
            // 배포가 끊길 일이 없다고 답한 뒤에는 이어 가는 실행도 받지 않는다
            eventually(() -> intake.status(pauseId).state().name().equals("DRAINED"), "새 실행을 받지 않는다");
            continuations.checkAll();
            assertThat(outcomeOf(card)).as("배포 중").isEqualTo("AWAITING_READY");
        } finally {
            intake.release(pauseId);
        }

        continuations.checkAll();
        idle();
        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(resumed()).hasSize(1);
    }


    @Test
    @DisplayName("하위 작업이 띄운 연결 카드를 마치면 준비가 끝날 때까지 그 하위 작업을 멈춘 채 두고, 준비가 끝나면 한 번만 다시 실행한다")
    void subtaskResumesOnceWhenReady() throws Exception {
        AgentExecution origin = originTurn();
        ConnectorBinding binding = preparingPlugin();
        String mark = held("메모정리");
        Long workId = create(origin, step(mark));
        eventually(() -> row(workId, 0).currentExecutionId() != null && submitted(mark), "하위 작업이 시작한다");
        UUID card = insertConnection(row(workId, 0).currentExecutionId(), origin.conversationId());
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "연결 카드를 띄운 하위 작업이 멈춘다");

        assertThat(buttons.close(dad, origin.conversationId(), card, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);
        idle();
        assertThat(outcomeOf(card)).isEqualTo("AWAITING_READY");
        assertThat(row(workId, 0).status()).as("쓸 수 없는 플러그인으로 다시 실행하지 않는다").isEqualTo(SubtaskStatus.PAUSED);
        String session = row(workId, 0).runtimeSessionId();
        assertThat(runsOf(session)).isEqualTo(1);

        change(binding, found -> found.ready(Instant.now()));
        continuations.checkAll();
        continuations.checkAll();
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "준비가 끝난 하위 작업이 이어 가 끝난다");
        assertThat(runsOf(session)).isEqualTo(2);
        assertThat(notices(origin)).as("하위 작업의 기다림은 대화에 알림 줄을 남기지 않는다").doesNotContain(WAITING);
    }


    /** 기본 비서에 붙었지만 반영을 기다려 아직 쓸 수 없는 플러그인을 만든다. */
    private ConnectorBinding preparingPlugin() {
        ConnectorCatalogTimes.expire();
        when(catalog.readCatalog()).thenReturn(List.of(new ConnectorManifest(PLUGIN, "검사용 메모", "", List.of(), "list_notes", "notes", 2,
            List.of(new ConnectorTool("list_notes", "READ", "none", null, null)))));
        ConnectorConnection connection = ConnectorConnection.pending(dad.id(), PLUGIN, Instant.now());
        connection.ready(Instant.now());
        Agent chief = agents.findAll().stream().filter(agent -> agent.code().equals(CHIEF)).findFirst().orElseThrow();
        ConnectorBinding binding = ConnectorBinding.pending(chief, connections.save(connection), "notes", Instant.now());
        binding.scheduleApply(Instant.now().plus(Duration.ofHours(1)));
        return bindings.save(binding);
    }


    /** 사용자의 글이 Hermes 에 넘어가기 전에 실패한다. 글만 남고 답이 없다. */
    private void failBeforeHandover(AgentExecution origin, String text) {
        stub().willFail(new ApiException(ErrorCode.HERMES_RUN_FAILED, "down"));
        assertThatThrownBy(() -> chat.send(dad, origin.conversationId(), text, CHIEF)).isInstanceOf(ApiException.class);
    }


    /** 답이 도는 동안 온 글을 그 판단 상태의 대기 글로 넣는다. */
    private void judged(AgentExecution origin, String text, PendingJudgment judgment, Long root) {
        queued(origin, text, false);
        pendingRows.change(origin.conversationId(), queue -> queue.withJudgment(queue.items().getLast().id(), judgment, root, Instant.now()));
    }


    private void queued(AgentExecution origin, String text, boolean held) {
        pendingRows.change(origin.conversationId(), queue -> new PendingMessages(held, List.of(new PendingMessage(1L, text, Instant.now()))));
    }


    /** 비서가 그 글에 답하는 동안 {@code during} 을 한다. */
    private void sendDeciding(AgentExecution origin, String text, Runnable during) {
        stub().beforeAwait(during);
        try {
            chat.send(dad, origin.conversationId(), text, CHIEF);
        } finally {
            stub().beforeAwait(() -> {
            });
        }
    }


    /** {@code turn} 이 연 답이 끝나기 직전에 온 글을 모델이 순수한 중지로 판단했지만 답이 먼저 끝난다. */
    private void stopLate(AgentExecution origin, Runnable during, Runnable turn) throws Exception {
        stub().beforeAwait(() -> {
            during.run();
            judged(origin, "아니 됐어", PendingJudgment.STOPPING, latest(origin));
        });
        try {
            turn.run();
            idle();
        } finally {
            stub().beforeAwait(() -> {
            });
        }
        assertThat(messages.findByConversationIdOrderByIdAsc(origin.conversationId())).filteredOn(line -> line.steerState() == SteerState.ALREADY_DONE)
            .extracting(ChatMessage::content).containsExactly("아니 됐어");
    }


    /** 지금 답하는 비서가 {@code connection_resume} 으로 정한 것과 같다. */
    private ConnectionResumeStatus decide(AgentExecution origin, boolean resume) {
        return resumes.decide(latest(origin), PLUGIN, resume);
    }


    private Long latest(AgentExecution origin) {
        return executions.findFirstByConversationIdOrderByIdDesc(origin.conversationId()).orElseThrow().id();
    }


    private boolean usedTool(AgentExecution origin) {
        Long latest = latest(origin);
        return executionEvents.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(latest)).stream()
            .anyMatch(event -> event.eventType() == ExecutionEventType.TOOL_STARTED);
    }


    private void change(ConnectorBinding binding, Consumer<ConnectorBinding> change) {
        ConnectorBinding found = bindings.findById(binding.id()).orElseThrow();
        change.accept(found);
        bindings.save(found);
    }


    /** 플러그인이 준비 중일 때 사람이 마친 연결 카드다. */
    private UUID finishedCard(AgentExecution origin) {
        UUID card = insertConnection(origin.id(), origin.conversationId());
        assertThat(buttons.close(dad, origin.conversationId(), card, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.CONNECTED);
        return card;
    }


    /** 연결 도구가 플러그인 연결을 부탁하며 남기는 모양의 열린 카드를 넣는다. 공개 번호를 돌려준다. */
    private UUID insertConnection(Long executionId, Long conversationId) {
        UUID publicId = UUID.randomUUID();
        Instant at = Instant.now();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, origin_execution_id, conversation_id, dedupe_key, args_sha256, args_json, created_at, expires_at,"
                + " handoff_need, handoff_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, 'READ', 'ALLOWED', TRUE, ?, ?, ?, ?, ?, ?, ?, 'CONNECTION', ?)",
            bytes(publicId), dad.id(), executions.findById(executionId).orElseThrow().agentId(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT,
            ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT), executionId, conversationId,
            UUID.randomUUID().toString(), "0".repeat(64), ServiceConnectArgs.plugin(PLUGIN).json(), Timestamp.from(at),
            Timestamp.from(at.plusSeconds(600)), Timestamp.from(at));
        return publicId;
    }


    private void idle() throws Exception {
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));
    }


    private List<HermesRunCommand> resumed() {
        return stub().received().stream().filter(command -> command.input().contains(REQUESTS)).toList();
    }


    private long runsOf(String session) {
        return stub().received().stream().filter(command -> session.equals(command.sessionId())).count();
    }


    private String outcomeOf(UUID card) {
        return jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(card));
    }


    private List<String> notices(AgentExecution origin) {
        return messages.findByConversationIdOrderByIdAsc(origin.conversationId()).stream()
            .filter(message -> message.role() == MessageRole.SYSTEM).map(message -> message.content()).toList();
    }
}
