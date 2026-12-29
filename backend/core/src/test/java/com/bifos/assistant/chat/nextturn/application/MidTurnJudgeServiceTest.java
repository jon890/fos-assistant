package com.bifos.assistant.chat.nextturn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnJudged;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict.Intent;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.MidTurnSwitch;
import com.bifos.assistant.chat.turn.application.TurnSteers;
import com.bifos.assistant.chat.turn.application.port.OpenWorksSource;
import com.bifos.assistant.chat.turn.config.MidTurnProperties;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.application.MidTurnJudgeExecutions;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.TaskScheduler;

/** 실제 대화 흐름으로 만들기 어려운 실패 길을 본다. 반영하다 난 예외, 판단 스레드 시작 실패, 오래 남은 표시의 정리다. */
class MidTurnJudgeServiceTest {

    private static final Long ROOM = 2L;
    private static final Long ROOT = 30L;
    private static final Long JUDGE_ROW = 31L;
    private static final Instant NOW = Instant.parse("2026-12-26T00:00:00Z");
    private static final Instant LONG_AGO = NOW.minus(Duration.ofHours(1));
    private static final MidTurnVerdict NEW = new MidTurnVerdict(Intent.NEW, false, null, null, false, null);
    private static final MidTurnVerdict STOP_WORK = new MidTurnVerdict(Intent.STOP, false, "work", "work:1", false, null);

    private final MidTurnSwitch midTurn = mock(MidTurnSwitch.class);
    private final PendingMessageStore store = mock(PendingMessageStore.class);
    private final ConversationRepository conversations = mock(ConversationRepository.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final TurnSteers steers = mock(TurnSteers.class);
    private final MidTurnJudgeRuns judgeRuns = mock(MidTurnJudgeRuns.class);
    private final MidTurnJudgeExecutions judgeRecords = mock(MidTurnJudgeExecutions.class);
    private final SteerService steer = mock(SteerService.class);
    private final SteerLedger ledger = mock(SteerLedger.class);
    private final OpenWorksSource works = mock(OpenWorksSource.class);
    private final NextTurnDispatcher dispatcher = mock(NextTurnDispatcher.class);
    private final BackgroundTasks backgroundTasks = mock(BackgroundTasks.class);
    private final Conversation conversation = mock(Conversation.class);
    private final List<Thread> started = new ArrayList<>();
    private PendingMessages queue = PendingMessages.EMPTY;

    private final MidTurnJudgeService judges = service();


    private MidTurnJudgeService service() {
        ConversationEventHub hub = mock(ConversationEventHub.class);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        MidTurnVerdictApplier applier = new MidTurnVerdictApplier(store, steers, steer, ledger, providing(mock(ChatService.class)), providing(works), hub, clock);
        return new MidTurnJudgeService(midTurn, store, conversations, users, judgeRuns, mock(MidTurnJudgeInput.class), judgeRecords, applier,
            providing(works), providing(dispatcher), hub, backgroundTasks, mock(TaskScheduler.class), clock);
    }


    @BeforeEach
    void setUp() {
        AppUser user = mock(AppUser.class);
        when(user.id()).thenReturn(1L);
        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(conversation.id()).thenReturn(ROOM);
        when(conversation.userId()).thenReturn(1L);
        when(conversations.findById(ROOM)).thenReturn(Optional.of(conversation));
        when(midTurn.properties()).thenReturn(new MidTurnProperties(true, ModelTier.INSTANT, Duration.ofSeconds(18)));
        when(store.read(ROOM)).thenAnswer(call -> queue);
        when(store.change(eq(ROOM), any())).thenAnswer(call -> {
            queue = call.<UnaryOperator<PendingMessages>>getArgument(1).apply(queue);
            return queue;
        });
        when(backgroundTasks.unstarted(anyString(), any())).thenAnswer(call -> {
            Thread thread = Thread.ofVirtual().unstarted(call.<Runnable>getArgument(1));
            started.add(thread);
            return thread;
        });
        when(steers.whileOpen(eq(ROOM), eq(ROOT), any(), any())).thenAnswer(open());
    }


    @Test
    @DisplayName("판단 결과를 반영하다 예외가 나면 판단 실패로 보고 그 글을 도는 답에 한 번 넣는다")
    void applyExceptionSteersOnce() throws InterruptedException {
        verdictIs(NEW);
        when(steers.whileOpen(eq(ROOM), eq(ROOT), any(), any())).thenThrow(new IllegalStateException("lock")).thenAnswer(open());
        Long id = add(PendingJudgment.JUDGING, null);

        judge();

        verify(steer).steer(conversation, id, "글", 1L, ROOT);
        assertThat(only().steering()).isTrue();
        assertThat(only().judgment()).isNull();
        verify(judgeRecords).recordVerdict(eq(JUDGE_ROW), contains("\"applied\":\"STEER\""));
        verify(dispatcher).tryNext(ROOM);
    }


    @Test
    @DisplayName("판단 실패로 넣는 것까지 예외가 나면 그 글을 나중에로 두어 판단 중에 갇히지 않게 한다")
    void repeatedApplyExceptionLeavesLater() throws InterruptedException {
        verdictIs(NEW);
        when(steers.whileOpen(eq(ROOM), eq(ROOT), any(), any())).thenThrow(new IllegalStateException("lock"));
        add(PendingJudgment.JUDGING, null);

        judge();

        assertThat(only().judgment()).isEqualTo(PendingJudgment.LATER);
        verifyNoInteractions(steer);
        verify(judgeRecords).recordVerdict(eq(JUDGE_ROW), contains("\"applied\":\"LATER\""));
    }


    @Test
    @DisplayName("반영하는 사이 다른 쪽이 그 글을 바꿨으면 예외가 나도 다시 반영하지 않고 반영한 결과를 비워 적는다")
    void changedMessageIsNotAppliedAgain() throws InterruptedException {
        verdictIs(NEW);
        when(steers.whileOpen(eq(ROOM), eq(ROOT), any(), any())).thenAnswer(call -> {
            queue = queue.withJudgment(only().id(), PendingJudgment.LATER, ROOT, null);
            throw new IllegalStateException("lock");
        });
        add(PendingJudgment.JUDGING, null);

        judge();

        verifyNoInteractions(steer);
        verify(judgeRecords).recordVerdict(eq(JUDGE_ROW), contains("\"applied\":null"));
    }


    @Test
    @DisplayName("판단하는 사이 답이 끝났으면 맡긴 일을 멈추라는 글은 그 일을 건드리지 않고 다음 차례로 넘긴다")
    void workStopAfterTurnEndedCarriesOver() throws InterruptedException {
        verdictIs(STOP_WORK);
        add(PendingJudgment.JUDGING, null);

        judge();

        assertThat(only().judgment()).isEqualTo(PendingJudgment.CARRY);
        verify(works, never()).stop(any(), any(), any());
        verify(judgeRecords).recordVerdict(eq(JUDGE_ROW), contains("\"applied\":\"CARRY\""));
    }


    @Test
    @DisplayName("맡긴 일을 그만두지 못한 뒤 답이 끝나 글을 넘겨도 멈추지 못한 까닭을 함께 적는다")
    void failedWorkStopThenEndedRecordsFailure() throws InterruptedException {
        verdictIs(STOP_WORK);
        when(steers.isOpen(ROOM, ROOT)).thenReturn(true);
        when(works.stop(any(), eq(ROOM), eq("work:1"))).thenThrow(new IllegalStateException("stop"));
        when(steers.whileOpen(eq(ROOM), eq(ROOT), any(), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(3).get());
        add(PendingJudgment.JUDGING, null);

        judge();

        assertThat(only().judgment()).isEqualTo(PendingJudgment.CARRY);
        verify(judgeRecords).recordVerdict(eq(JUDGE_ROW), contains("\"applied\":\"CARRY\",\"failure\":\"STOP_FAILED\""));
    }


    @Test
    @DisplayName("맡긴 일만 그만둔 글이라고 적지 못하면 글을 버리지 않고 도는 답에 넣어 비서가 읽게 한다")
    void failedWorkStopRecordSteers() throws InterruptedException {
        verdictIs(STOP_WORK);
        when(steers.isOpen(ROOM, ROOT)).thenReturn(true);
        when(works.stop(any(), eq(ROOM), eq("work:1"))).thenReturn(true);
        when(ledger.recordWorkStopped(eq(conversation), any(), eq(1L), any())).thenThrow(new IllegalStateException("db"));
        Long id = add(PendingJudgment.JUDGING, null);

        judge();

        verify(steer).steer(conversation, id, "글", 1L, ROOT);
        assertThat(only().steering()).isTrue();
    }


    @Test
    @DisplayName("판단 스레드를 띄우지 못하면 기다리던 글을 모두 판단 없이 도는 답에 넣는다")
    void threadFailureSteersWaiting() {
        doThrow(new IllegalStateException("shutdown")).when(backgroundTasks).unstarted(anyString(), any());
        Long first = add(PendingJudgment.JUDGING, null);
        Long second = add(PendingJudgment.JUDGING, null);
        Long other = add(PendingJudgment.LATER, null);

        judges.start(ROOM);

        verifyNoInteractions(judgeRuns);
        verify(steer).steer(conversation, first, "글", 1L, ROOT);
        verify(steer).steer(conversation, second, "글", 1L, ROOT);
        assertThat(queue.find(other)).map(PendingMessage::judgment).contains(PendingJudgment.LATER);
        assertThat(judges.judging(ROOM)).isFalse();
    }


    @Test
    @DisplayName("오래 남은 판단 중 글은 나중에로, 멈추는 중 글은 멈춘 줄의 보통 글로 돌린다")
    void sweepReleasesOldMarks() {
        Long judging = add(PendingJudgment.JUDGING, LONG_AGO);
        Long stopping = add(PendingJudgment.STOPPING, LONG_AGO);

        judges.sweepStale(ROOM);

        assertThat(queue.find(judging)).map(PendingMessage::judgment).contains(PendingJudgment.LATER);
        assertThat(queue.find(stopping).orElseThrow().judgment()).isNull();
        assertThat(queue.held()).isTrue();
    }


    @Test
    @DisplayName("상한이 지나지 않은 판단 표시는 정리하지 않는다")
    void sweepKeepsRecentMarks() {
        add(PendingJudgment.JUDGING, NOW.minusSeconds(62));

        judges.sweepStale(ROOM);

        assertThat(only().judgment()).isEqualTo(PendingJudgment.JUDGING);
    }


    private void verdictIs(MidTurnVerdict verdict) {
        when(judgeRuns.judge(any(), eq(ROOT), any(), any())).thenReturn(new MidTurnJudged(verdict, JUDGE_ROW, 5L));
    }


    private Long add(PendingJudgment judgment, Instant since) {
        queue = queue.append("글", LONG_AGO);
        Long id = queue.items().getLast().id();
        queue = queue.withJudgment(id, judgment, ROOT, since);
        return id;
    }


    private PendingMessage only() {
        assertThat(queue.items()).hasSize(1);
        return queue.items().getFirst();
    }


    private void judge() throws InterruptedException {
        judges.start(ROOM);
        for (Thread thread : List.copyOf(started)) {
            assertThat(thread.join(Duration.ofSeconds(10))).as("판단 스레드 종료").isTrue();
        }
    }


    private static Answer<Object> open() {
        return call -> call.<Supplier<?>>getArgument(2).get();
    }


    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providing(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(bean);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }
}
