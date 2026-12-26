package com.bifos.assistant.quality.application;

import com.bifos.assistant.chat.conversation.domain.Followed;
import java.util.UUID;
import java.util.function.Consumer;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.nextturn.application.MidTurnJudgeService;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.nextturn.application.SteerService;
import com.bifos.assistant.chat.turn.application.dto.PendingQueue;
import java.util.Optional;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.quality.application.dto.MidTurnSend;
import com.bifos.assistant.quality.application.dto.TurnOutcome;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.reply.application.dto.ReplyPick;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.dto.TurnMark;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.quality.screenaction.domain.EvalActionRejected;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** 문항 보내기가 끝남, 시간 초과, 한도 거절, 그 밖의 거절을 나눠 돌려주는지 본다. Hermes 와 DB 없이 대역으로 본다. */
class TurnDriverTest {

    private static final CurrentUser EVALUATION = new CurrentUser(7L, "evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);
    private static final Long CONVERSATION = 11L;

    private final ChatService chat = mock(ChatService.class);
    private final TurnCancellation turns = mock(TurnCancellation.class);
    private final PendingMessageService pending = mock(PendingMessageService.class);
    private final SteerService steer = mock(SteerService.class);
    private final MidTurnJudgeService judge = mock(MidTurnJudgeService.class);
    private final AgentDelegationService delegations = mock(AgentDelegationService.class);
    private final DeployCheckObserver observer = mock(DeployCheckObserver.class);
    private final Clock clock = Clock.systemUTC();
    private TurnDriver driver;


    @BeforeEach
    void setUp() {
        BackgroundTasks background = new BackgroundTasks() {
            @Override
            public Thread start(String name, Runnable task) {
                return Thread.ofVirtual().name(name).start(task);
            }


            @Override
            public Thread unstarted(String name, Runnable task) {
                return Thread.ofVirtual().name(name).unstarted(task);
            }
        };
        QualityProperties properties = new QualityProperties(Duration.ofMinutes(10), Duration.ofMillis(10), Duration.ofDays(30), "0 15 5 * * *",
            "classpath:quality/bundles/", null, Duration.ofMinutes(30));
        driver = new TurnDriver(chat, mock(AttachmentService.class), pending, steer, judge, turns, delegations, observer, background, LiveProperties.fixed(QualityProperties.class, properties), clock);
        when(observer.roots(CONVERSATION)).thenReturn(List.of());
        when(turns.markOf(CONVERSATION)).thenReturn(TurnMark.NONE);
    }


    @Test
    @DisplayName("답장이 없어도 실제 사용과 같은 흐르는 경로로 보내고, 돌아오면 끝남이다")
    void returnsDoneWhenStreamReturns() {
        assertThat(driver.send(EVALUATION, CONVERSATION, "질문", List.of(), Instant.now().plusSeconds(5))).isEqualTo(TurnOutcome.DONE);
        verify(chat).streamEvaluation(eq(EVALUATION), eq(CONVERSATION), eq("질문"), anyList(), isNull(), any());
    }


    @Test
    @DisplayName("그 대화에서 처음 시작한 실행 번호만 받아 두고, 한 번 꺼내면 비운다")
    void remembersFirstStartedExecution() {
        doAnswer(invocation -> {
            Consumer<ChatEvent> onEvent = invocation.getArgument(5);
            onEvent.accept(ChatEvent.started(UUID.randomUUID(), 501L, null));
            onEvent.accept(ChatEvent.started(UUID.randomUUID(), 502L, null));
            return null;
        }).when(chat).streamEvaluation(any(), anyLong(), any(), anyList(), any(), any());

        driver.send(EVALUATION, CONVERSATION, "질문", List.of(), Instant.now().plusSeconds(5));
        driver.send(EVALUATION, CONVERSATION, "둘째 질문", List.of(), Instant.now().plusSeconds(5));

        assertThat(driver.takeFirstStarted(CONVERSATION)).isEqualTo(501L);
        assertThat(driver.takeFirstStarted(CONVERSATION)).isNull();
    }


    @Test
    @DisplayName("다음 차례를 답 중에 보내면 앞 답이 판단 대상 turn 으로 도는 동안 대기 줄에 입력창 글로 한 번 넣고, 판단 표시를 받았는지 적는다")
    void sendsNextTurnWhileAnswerRuns() throws InterruptedException {
        CountDownLatch enqueued = new CountDownLatch(1);
        doAnswer(invocation -> {
            // 답이 도는 동안 대기 줄에 글이 들어올 때까지 끝나지 않는다
            enqueued.await(5, TimeUnit.SECONDS);
            return null;
        }).when(chat).streamEvaluation(any(), anyLong(), any(), anyList(), any(), any());
        when(steer.runningRoot(CONVERSATION)).thenReturn(Optional.of(90L));
        PendingMessage added = new PendingMessage(3L, "그만해", Instant.now(), null, false, null, null, PendingJudgment.JUDGING, 90L, Instant.now(), PlanEdit.NONE, false, false, TextSource.PERSON, null, true, Followed.NONE);
        when(pending.enqueueEvaluation(EVALUATION, CONVERSATION, "그만해")).thenAnswer(invocation -> {
            enqueued.countDown();
            return new PendingQueue(false, List.of(added), added);
        });
        MidTurnSend midTurn = new MidTurnSend("그만해");

        assertThat(driver.send(EVALUATION, CONVERSATION, "놀이 열 가지를 자세히 정리해 줘", List.of(), null, Instant.now().plusSeconds(5),
            driver.whileRunning(EVALUATION, CONVERSATION, midTurn)))
                .isEqualTo(TurnOutcome.DONE);

        verify(pending).enqueueEvaluation(EVALUATION, CONVERSATION, "그만해");
        assertThat(midTurn.sent()).isTrue();
        assertThat(midTurn.judged()).isTrue();
    }


    @Test
    @DisplayName("답 중 글이 대기 줄에서 빠졌어도 판단 스레드가 기록을 저장하는 중이면 끝나지 않음이고, 줄이 비고 스레드도 끝나야 끝남이다")
    void midTurnSettlesOnlyAfterJudgeRecords() {
        PendingMessage waiting = new PendingMessage(3L, "그만해", Instant.now(), null, false, null, null, PendingJudgment.JUDGING, 90L, Instant.now(), PlanEdit.NONE, false, false, TextSource.PERSON, null, true, Followed.NONE);
        when(pending.queue(EVALUATION, CONVERSATION))
            .thenReturn(new PendingQueue(false, List.of(waiting), null))
            .thenReturn(new PendingQueue(false, List.of(), null));
        // 판단이 대기 글을 반영해 줄에서 뺀 뒤 INTENT_JUDGED 를 따로 저장하는 동안이다
        when(judge.judging(CONVERSATION)).thenReturn(true, false);

        assertThat(driver.midTurnSettled(EVALUATION, CONVERSATION)).as("줄에 판단 중인 글").isFalse();
        assertThat(driver.midTurnSettled(EVALUATION, CONVERSATION)).as("줄은 비었지만 기록 저장 중").isFalse();
        assertThat(driver.midTurnSettled(EVALUATION, CONVERSATION)).as("기록까지 끝남").isTrue();
    }


    @Test
    @DisplayName("앞 답이 판단 대상 turn 이 되기 전에 끝나면 답 중 글을 대기 줄에 넣지 않고 보내지 않음으로 남긴다")
    void skipsMidTurnSendWhenAnswerEndsFirst() {
        when(steer.runningRoot(CONVERSATION)).thenReturn(Optional.empty());
        MidTurnSend midTurn = new MidTurnSend("그만해");

        assertThat(driver.send(EVALUATION, CONVERSATION, "안녕", List.of(), null, Instant.now().plusSeconds(5),
            driver.whileRunning(EVALUATION, CONVERSATION, midTurn))).isEqualTo(TurnOutcome.DONE);

        verify(pending, never()).enqueueEvaluation(any(), anyLong(), any());
        assertThat(midTurn.sent()).isFalse();
        assertThat(midTurn.judged()).isFalse();
    }


    @Test
    @DisplayName("가리킨 답이 있으면 그 메시지 전체를 집은 답장으로 보낸다")
    void sendsReplyToEarlierAnswer() {
        assertThat(driver.send(EVALUATION, CONVERSATION, "마트로 할게", List.of(), 41L, Instant.now().plusSeconds(5)))
            .isEqualTo(TurnOutcome.DONE);
        verify(chat).streamEvaluation(eq(EVALUATION), eq(CONVERSATION), eq("마트로 할게"), anyList(),
            eq(new ReplyPick(41L, null, null)), any());
    }


    @Test
    @DisplayName("실행 줄이 생기기 전 사용자 한도로 거절되면 한도 거절, 다른 까닭이면 거절이다")
    void mapsRejections() {
        doThrow(new ApiException(ErrorCode.USER_BUSY, "busy")).when(chat).streamEvaluation(any(), anyLong(), any(), anyList(), any(), any());
        assertThat(driver.send(EVALUATION, CONVERSATION, "질문", List.of(), Instant.now().plusSeconds(5))).isEqualTo(TurnOutcome.BUSY);

        doThrow(new ApiException(ErrorCode.VALIDATION_FAILED, "bad")).when(chat).streamEvaluation(any(), anyLong(), any(), anyList(), any(), any());
        assertThat(driver.send(EVALUATION, CONVERSATION, "질문", List.of(), Instant.now().plusSeconds(5))).isEqualTo(TurnOutcome.REJECTED);
    }


    @Test
    @DisplayName("turn 이 끝난 대화는 남은 일 멈추기를 고를 때만 맡긴 자식 실행을 멈춘다")
    void settleStopsDelegatedWorkOnlyWhenAsked() {
        AgentExecution root = mock(AgentExecution.class);
        when(root.id()).thenReturn(5L);
        when(observer.roots(CONVERSATION)).thenReturn(List.of(root));

        driver.settle(EVALUATION, CONVERSATION);
        verify(delegations, never()).stopRunningChildrenOf(anyLong());

        driver.settle(EVALUATION, CONVERSATION, true);
        verify(delegations).stopRunningChildrenOf(5L);
        verify(delegations).stopUnparented(5L);
    }


    @Test
    @DisplayName("실행이 도는 중 차례 동작이 거절되면 보내기 대기를 끝내고, 실행 중지는 부르는 쪽에 맡긴다")
    void propagatesDuringActionRejectionWhileTurnRuns() {
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).when(chat).streamEvaluation(any(), anyLong(), any(), anyList(), any(), any());
        when(turns.markOf(CONVERSATION)).thenReturn(new TurnMark(true, 99L));
        EvalActionRejected rejected = new EvalActionRejected("서버가 거절했어요 BROWSER_APPROVAL_RUNNING");

        try {
            assertThatThrownBy(() -> driver.send(EVALUATION, CONVERSATION, "질문", List.of(), null, Instant.now().plusSeconds(1), () -> {
                throw rejected;
            })).isSameAs(rejected);
            verify(chat, never()).stop(any(), anyLong());
        } finally {
            release.countDown();
        }
    }


    @Test
    @DisplayName("차례가 닫혔어도 루트 종료 기록과 맡긴 일 정리가 끝나기까지 사용량 수집을 기다린다")
    void waitsForRootAndDelegationAfterTurnCloses() {
        AgentExecution root = mock(AgentExecution.class);
        when(observer.roots(CONVERSATION)).thenReturn(List.of(root));
        when(root.status()).thenReturn(ExecutionStatus.RUNNING, ExecutionStatus.CANCELLED, ExecutionStatus.CANCELLED);
        when(observer.delegationSettled(CONVERSATION)).thenReturn(false, true);

        assertThat(driver.awaitStopped(CONVERSATION)).isTrue();

        verify(root, atLeastOnce()).status();
        verify(observer, times(2)).delegationSettled(CONVERSATION);
    }


    @Test
    @DisplayName("마감이 지나면 도는 turn 을 멈추고 시간 초과다")
    void timesOutAndStopsTheTurn() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).when(chat).streamEvaluation(any(), anyLong(), any(), anyList(), any(), any());
        when(turns.markOf(CONVERSATION)).thenReturn(new TurnMark(true, 99L));
        // 멈추면 막혀 있던 보내기가 돌아온다. 실제로는 Hermes run 이 멈춰 turn 이 닫힌다.
        doAnswer(invocation -> {
            release.countDown();
            return null;
        }).when(chat).stop(EVALUATION, 99L);

        TurnOutcome outcome = driver.send(EVALUATION, CONVERSATION, "질문", List.of(), Instant.now().plusMillis(50));

        assertThat(outcome).isEqualTo(TurnOutcome.TIMED_OUT);
        verify(chat, atLeastOnce()).stop(EVALUATION, 99L);
    }


    @Test
    @DisplayName("평가 대화를 멈출 때는 대기 글이 새 차례를 열지 않게 중지보다 먼저 대기 줄을 멈춘다")
    void holdsPendingQueueBeforeStopping() {
        when(turns.markOf(CONVERSATION)).thenReturn(new TurnMark(true, 99L));

        driver.stopConversation(EVALUATION, CONVERSATION);

        InOrder order = inOrder(pending, chat);
        order.verify(pending).hold(EVALUATION, CONVERSATION);
        order.verify(chat).stop(EVALUATION, 99L);
    }
}
