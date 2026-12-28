package com.bifos.assistant.connector.handoff.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.browser.lock.application.dto.BrowserTurnHold;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest.GiveBack;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import com.bifos.assistant.chat.turn.application.dto.TurnMark;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.ApplicationEventPublisher;

class HandoffLoginContinuationTest {

    private static final CurrentUser OWNER = new CurrentUser(1L, "owner@example.com", "주인", 2L, UserRole.MEMBER);
    private static final Long CONVERSATION_ID = 3L;
    private static final Long AGENT_ID = 4L;
    /** 카드를 띄운 turn 의 루트 실행이다. 이어 간 답이 그 답을 잇는다. */
    private static final Long ORIGIN_ID = 5L;
    private static final UUID CARD = UUID.randomUUID();
    private static final BrowserTurnHold HOLD = new BrowserTurnHold("turn:5", 1L, BrowserTurnHold.Kind.RESUMING);

    private final ConversationAccess access = mock(ConversationAccess.class);
    private final AgentService agents = mock(AgentService.class);
    private final TurnCancellation turns = mock(TurnCancellation.class);
    private final ChatService chat = mock(ChatService.class);
    private final ConversationEventHub events = mock(ConversationEventHub.class);
    private final ConversationNotices notices = mock(ConversationNotices.class);
    private final BackgroundTasks tasks = mock(BackgroundTasks.class);
    private final BooleanSupplier close = mock(BooleanSupplier.class);
    private final TurnHandle handle = mock(TurnHandle.class);
    private final DeployIntake intake = mock(DeployIntake.class);
    private final HandoffLoginTurns loginTurns = mock(HandoffLoginTurns.class);
    private final AtomicInteger admissions = new AtomicInteger();
    private final HandoffLoginContinuation continuation = new HandoffLoginContinuation(
        access, agents, turns, chat, events, notices, tasks, intake, loginTurns, mock(ApplicationEventPublisher.class));


    @BeforeEach
    void setUp() {
        Conversation conversation = Conversation.startedBy(OWNER.id(), "보관한 대화", AGENT_ID, Instant.EPOCH);
        when(access.requireOwn(OWNER, CONVERSATION_ID)).thenReturn(conversation);
        Agent agent = mock(Agent.class);
        when(agent.code()).thenReturn("assistant");
        when(agents.requireById(AGENT_ID)).thenReturn(agent);
        when(turns.open(OWNER.id(), CONVERSATION_ID)).thenReturn(handle);
        when(intake.admitFollowUp()).thenAnswer(invocation -> {
            admissions.incrementAndGet();
            return Optional.of(new Admission(admissions::decrementAndGet));
        });
    }


    @Test
    @DisplayName("실행 자리를 잡고 카드를 한 번 닫은 뒤 카드 로그인 잠금이 풀리기를 기다려 같은 대화에서 그 사이트 이름을 붙인 글로 카드가 있던 답을 이어 간다")
    void resumesConversationAfterClosingCard() {
        when(close.getAsBoolean()).thenReturn(true);
        when(loginTurns.hold(OWNER.id(), ORIGIN_ID)).thenReturn(Optional.of(HOLD));

        assertThat(continuation.resume(login(HandoffNeed.LOGIN))).isEqualTo(HandoffCloseResult.RESUMED);
        var order = inOrder(turns, loginTurns, close);
        order.verify(turns).open(OWNER.id(), CONVERSATION_ID);
        order.verify(loginTurns).hold(OWNER.id(), ORIGIN_ID);
        order.verify(close).getAsBoolean();
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(tasks).start(anyString(), task.capture());
        task.getValue().run();
        ArgumentCaptor<Consumer<ChatEvent>> relay = ArgumentCaptor.captor();
        verify(chat).runContinuation(eq(OWNER), eq(CONVERSATION_ID), eq(handle),
            eq("[네이버 쇼핑] 로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요. 다른 일은 그대로 두세요."), eq(ORIGIN_ID), relay.capture());
        verify(turns).close(handle);
        var woke = inOrder(loginTurns, chat);
        woke.verify(loginTurns).awaitLoginSettled(eq(OWNER.id()), any());
        woke.verify(chat).runContinuation(eq(OWNER), eq(CONVERSATION_ID), eq(handle), anyString(), eq(ORIGIN_ID), any());
        // 이어 가는 turn 의 루트 실행이 생기면 카드를 띄운 turn 의 브라우저 차례 자리를 물려받고, 사건은 대화로 그대로 보낸다
        ChatEvent started = ChatEvent.started(null, 42L, null);
        relay.getValue().accept(started);
        verify(loginTurns).continued(OWNER.id(), ORIGIN_ID, 42L);
        verify(events).publish(CONVERSATION_ID, started);
        assertThat(admissions).as("이어 가기가 끝나면 배포 입장권을 닫는다").hasValue(0);
        verify(loginTurns).release(OWNER.id(), HOLD);
    }


    @Test
    @DisplayName("연결 카드는 연결을 마쳤다는 글로 이어 간다")
    void resumesConnectionWithConnectionText() {
        when(close.getAsBoolean()).thenReturn(true);

        assertThat(continuation.resume(login(HandoffNeed.CONNECTION))).isEqualTo(HandoffCloseResult.RESUMED);
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(tasks).start(anyString(), task.capture());
        task.getValue().run();
        verify(chat).runContinuation(eq(OWNER), eq(CONVERSATION_ID), eq(handle), eq("[네이버 쇼핑] 연결을 마쳤어요. 멈춘 단계부터 이어서 해 주세요. 다른 일은 그대로 두세요."), eq(ORIGIN_ID), any());
    }


    @Test
    @DisplayName("로그인 뒤 실행이 실패하면 종료 오류를 보내고 그 대화에 안내를 남긴다")
    void reportsFailedContinuation() {
        when(close.getAsBoolean()).thenReturn(true);
        doThrow(new ApiException(ErrorCode.HERMES_RUN_FAILED, "Hermes 요청 상세"))
            .when(chat).runContinuation(eq(OWNER), eq(CONVERSATION_ID), eq(handle), anyString(), eq(ORIGIN_ID), any());
        assertThat(continuation.resume(login(HandoffNeed.LOGIN))).isEqualTo(HandoffCloseResult.RESUMED);
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(tasks).start(anyString(), task.capture());

        task.getValue().run();

        String notice = "작업을 이어 가지 못했어요. 다시 맡겨 주세요.";
        verify(events).publish(CONVERSATION_ID, ChatEvent.error(ErrorCode.HERMES_RUN_FAILED.name(), notice));
        verify(notices).post(CONVERSATION_ID, notice);
        verify(turns).close(handle);
    }


    @Test
    @DisplayName("연결 카드처럼 실패 글을 따로 준 이어 가기가 실패하면 로그인 글 대신 그 글을 화면과 대화에 한 번 남긴다")
    void failureUsesGivenNotice() {
        when(close.getAsBoolean()).thenReturn(true);
        doThrow(new ApiException(ErrorCode.HERMES_RUN_FAILED, "failed")).when(chat)
            .runContinuation(eq(OWNER), eq(CONVERSATION_ID), eq(handle), anyString(), eq(ORIGIN_ID), any());

        continuation.resume(login(HandoffNeed.CONNECTION).withFailedNotice("Gmail 일을 이어 가지 못했어요."));
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(tasks).start(anyString(), task.capture());
        task.getValue().run();

        verify(events).publish(CONVERSATION_ID, ChatEvent.error(ErrorCode.HERMES_RUN_FAILED.name(), "Gmail 일을 이어 가지 못했어요."));
        verify(notices).post(CONVERSATION_ID, "Gmail 일을 이어 가지 못했어요.");
        verify(turns).close(handle);
    }


    @Test
    @DisplayName("닫은 카드는 루트 실행이 생기기 전에 실패하면 되돌리고 다시 누르라고 알리며, 실행이 생긴 뒤에 실패하면 되돌리지 않고 따로 준 실패 글을 남긴다")
    void givesCardBackOnlyBeforeExecutionStarts() {
        for (boolean started : List.of(false, true)) {
            clearInvocations(tasks, notices);
            when(close.getAsBoolean()).thenReturn(true);
            Runnable notStarted = mock(Runnable.class);
            doAnswer(call -> {
                if (started) {
                    call.<Consumer<ChatEvent>>getArgument(5).accept(ChatEvent.started(null, 42L, null));
                }
                throw new ApiException(ErrorCode.HERMES_RUN_FAILED, "failed");
            }).when(chat).runContinuation(eq(OWNER), eq(CONVERSATION_ID), eq(handle), anyString(), eq(ORIGIN_ID), any());

            continuation.resume(new LoginContinuationRequest(OWNER, CONVERSATION_ID, ORIGIN_ID, "이어 갈 글", close, CARD, new GiveBack(notStarted, "다시 눌러 주세요."))
                .withFailedNotice("Gmail 일을 이어 가지 못했어요."));
            ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
            verify(tasks).start(anyString(), task.capture());
            task.getValue().run();

            verify(notStarted, times(started ? 0 : 1)).run();
            verify(notices).post(CONVERSATION_ID, started ? "Gmail 일을 이어 가지 못했어요." : "다시 눌러 주세요.");
        }
    }


    @Test
    @DisplayName("대화가 실행 중이어서 자리를 잡을 수 없으면 로그인 카드를 열어 둔다")
    void leavesCardOpenWhileConversationIsBusy() {
        when(turns.open(OWNER.id(), CONVERSATION_ID)).thenThrow(new ApiException(ErrorCode.CONVERSATION_BUSY, "busy"));

        assertThatThrownBy(() -> continuation.resume(login(HandoffNeed.LOGIN)))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.CONVERSATION_BUSY));
        verifyNoInteractions(close, chat, tasks);
    }


    @Test
    @DisplayName("배포가 끊길 일이 없다고 답한 뒤면 카드를 닫지 않고 업데이트 중으로 거절해 카드를 남긴다")
    void leavesCardOpenWhileDeployIsDrained() {
        when(intake.admitFollowUp()).thenReturn(Optional.empty());

        assertThatThrownBy(() -> continuation.resume(login(HandoffNeed.LOGIN)))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.SERVICE_UPDATING));
        verifyNoInteractions(close, chat, tasks);
        verify(turns, never()).open(OWNER.id(), CONVERSATION_ID);
    }


    @Test
    @DisplayName("다른 요청이 먼저 카드를 닫았으면 실행 자리를 놓고 작업을 이어 가지 않는다")
    void releasesSlotWithoutRepeatingClosedCard() {
        when(loginTurns.hold(OWNER.id(), ORIGIN_ID)).thenReturn(Optional.of(HOLD));

        assertThat(continuation.resume(login(HandoffNeed.LOGIN))).isEqualTo(HandoffCloseResult.ALREADY_CLOSED);
        verify(turns).close(handle);
        verify(loginTurns).release(OWNER.id(), HOLD);
        assertThat(admissions).as("배포 입장권").hasValue(0);
        verifyNoInteractions(chat, tasks);
    }


    @Test
    @DisplayName("기다리는 사람이 없는 이어 가기는 대화가 바쁘면 미뤘다가 다음 turn 을 정하는 자리가 그 대화를 볼 때 한 번 연다")
    void defersUntilNextTurnIsDecided() {
        when(turns.open(OWNER.id(), CONVERSATION_ID))
            .thenThrow(new ApiException(ErrorCode.CONVERSATION_BUSY, "busy"))
            .thenThrow(new ApiException(ErrorCode.CONVERSATION_BUSY, "busy"))
            .thenReturn(handle);
        when(turns.markOf(CONVERSATION_ID)).thenReturn(new TurnMark(true, null));
        when(close.getAsBoolean()).thenReturn(true);
        Runnable announce = mock(Runnable.class);

        assertThat(continuation.resumeWhenIdle(login(HandoffNeed.LOGIN), announce)).isTrue();
        assertThat(continuation.conversations()).containsExactly(CONVERSATION_ID);
        verifyNoInteractions(close, tasks);

        assertThat(continuation.start(99L)).as("미룬 것이 없는 대화").isFalse();
        assertThat(continuation.start(CONVERSATION_ID)).as("아직 바쁘면 차례를 붙잡고 그대로 둔다").isTrue();
        verifyNoInteractions(close, tasks);
        assertThat(continuation.start(CONVERSATION_ID)).isTrue();
        verify(close).getAsBoolean();
        verify(tasks).start(anyString(), any());
        assertThat(continuation.conversations()).isEmpty();
        assertThat(continuation.start(CONVERSATION_ID)).as("한 번만 연다").isFalse();
        verifyNoInteractions(announce);
    }


    @Test
    @DisplayName("배포가 새 실행을 받지 않는 동안 끝난 이어 가기는 미뤘다가 받지 않기가 풀린 뒤 다음 turn 을 정하는 자리가 연다")
    void defersWhileDeployIsDrained() {
        when(intake.admitFollowUp()).thenReturn(Optional.empty());
        when(turns.markOf(CONVERSATION_ID)).thenReturn(TurnMark.NONE);
        when(close.getAsBoolean()).thenReturn(true);
        Runnable announce = mock(Runnable.class);

        assertThat(continuation.resumeWhenIdle(login(HandoffNeed.LOGIN), announce)).isTrue();
        assertThat(continuation.conversations()).containsExactly(CONVERSATION_ID);
        assertThat(continuation.start(CONVERSATION_ID)).as("아직 받지 않으면 그대로 둔다").isTrue();
        verifyNoInteractions(close, tasks, announce);

        when(intake.admitFollowUp()).thenReturn(Optional.of(new Admission(() -> {
        })));
        assertThat(continuation.start(CONVERSATION_ID)).isTrue();
        verify(close).getAsBoolean();
        verify(tasks).start(anyString(), any());
        assertThat(continuation.conversations()).isEmpty();
        verifyNoInteractions(announce);
    }


    @Test
    @DisplayName("배포 중이라 거절된 뒤 미루기 전에 받지 않기가 풀려도 미룬 직후 다시 열어 이어 가기를 놓치지 않는다")
    void startsWhenDeployReopensBeforeDeferral() {
        when(intake.admitFollowUp())
            .thenReturn(Optional.empty())
            .thenReturn(Optional.of(new Admission(() -> {
            })));
        when(turns.markOf(CONVERSATION_ID)).thenReturn(TurnMark.NONE);
        when(close.getAsBoolean()).thenReturn(true);
        Runnable announce = mock(Runnable.class);

        assertThat(continuation.resumeWhenIdle(login(HandoffNeed.LOGIN), announce)).isTrue();

        verify(tasks).start(anyString(), any());
        assertThat(continuation.conversations()).isEmpty();
        verifyNoInteractions(announce);
    }


    @Test
    @DisplayName("미룬 이어 가기를 바쁨이나 배포 밖의 까닭으로 열지 못하면 붙잡은 브라우저 자리를 놓고 카드를 띄우는 일을 부르고 버린다")
    void announcesWhenDeferredContinuationCannotStart() {
        when(loginTurns.holdDeferred(OWNER.id(), ORIGIN_ID)).thenReturn(Optional.of(HOLD));
        when(turns.open(OWNER.id(), CONVERSATION_ID)).thenThrow(new ApiException(ErrorCode.CONVERSATION_BUSY, "busy"));
        when(turns.markOf(CONVERSATION_ID)).thenReturn(new TurnMark(true, null));
        Runnable announce = mock(Runnable.class);
        assertThat(continuation.resumeWhenIdle(login(HandoffNeed.LOGIN), announce)).isTrue();

        verify(loginTurns, never()).release(anyLong(), any());
        doThrow(new ApiException(ErrorCode.FORBIDDEN, "agent")).when(agents).requireStartable(OWNER, "assistant");
        assertThat(continuation.start(CONVERSATION_ID)).isFalse();

        verify(loginTurns).release(OWNER.id(), HOLD);
        verify(announce).run();
        verifyNoInteractions(close);
        assertThat(continuation.conversations()).isEmpty();
    }


    @Test
    @DisplayName("같은 대화에서 다른 사이트의 이어 가기가 함께 미뤄지면 덮어쓰지 않고 미룬 순서대로 turn 마다 하나씩 연다")
    void keepsEveryDeferredContinuationOfConversation() {
        when(turns.open(OWNER.id(), CONVERSATION_ID))
            .thenThrow(new ApiException(ErrorCode.CONVERSATION_BUSY, "busy"))
            .thenThrow(new ApiException(ErrorCode.CONVERSATION_BUSY, "busy"))
            .thenReturn(handle);
        when(turns.markOf(CONVERSATION_ID)).thenReturn(new TurnMark(true, null));
        BooleanSupplier otherClose = mock(BooleanSupplier.class);
        when(close.getAsBoolean()).thenReturn(true);
        when(otherClose.getAsBoolean()).thenReturn(true);
        Runnable announce = mock(Runnable.class);
        LoginContinuationRequest other = new LoginContinuationRequest(
            OWNER, CONVERSATION_ID, 6L, HandoffNeed.LOGIN.doneFor("다른 쇼핑", false), otherClose);

        assertThat(continuation.resumeWhenIdle(login(HandoffNeed.LOGIN), announce)).isTrue();
        assertThat(continuation.resumeWhenIdle(other, announce)).isTrue();

        assertThat(continuation.start(CONVERSATION_ID)).isTrue();
        verify(close).getAsBoolean();
        verifyNoInteractions(otherClose);
        assertThat(continuation.conversations()).as("남은 것은 다음 turn 을 정할 때 연다").containsExactly(CONVERSATION_ID);

        assertThat(continuation.start(CONVERSATION_ID)).isTrue();
        verify(otherClose).getAsBoolean();
        assertThat(continuation.conversations()).isEmpty();
        verifyNoInteractions(announce);
    }


    @Test
    @DisplayName("답이 도는 중에 같은 카드를 두 번 누르면 이어 가기를 하나만 미루고, 두 번째가 붙잡은 브라우저 자리는 바로 놓는다")
    void defersSameCardOnce() {
        BrowserTurnHold second = new BrowserTurnHold("turn:5", 2L, BrowserTurnHold.Kind.RESUMING);
        when(loginTurns.holdDeferred(OWNER.id(), ORIGIN_ID)).thenReturn(Optional.of(HOLD), Optional.of(second));
        when(turns.open(OWNER.id(), CONVERSATION_ID))
            .thenThrow(new ApiException(ErrorCode.CONVERSATION_BUSY, "busy"))
            .thenThrow(new ApiException(ErrorCode.CONVERSATION_BUSY, "busy"))
            .thenReturn(handle);
        when(turns.markOf(CONVERSATION_ID)).thenReturn(new TurnMark(true, null));
        when(close.getAsBoolean()).thenReturn(true);
        LoginContinuationRequest pressed = new LoginContinuationRequest(OWNER, CONVERSATION_ID, ORIGIN_ID, "이어서", close, CARD, null);
        Runnable announce = mock(Runnable.class);

        assertThat(continuation.resumeWhenIdle(pressed, announce)).isTrue();
        assertThat(continuation.resumeWhenIdle(pressed, announce)).as("이미 이어 가기로 했다고 답한다").isTrue();
        verify(loginTurns).release(OWNER.id(), second);
        verify(loginTurns, never()).release(OWNER.id(), HOLD);

        assertThat(continuation.start(CONVERSATION_ID)).isTrue();
        assertThat(continuation.start(CONVERSATION_ID)).as("두 번째 이어 가기는 없다").isFalse();
        verify(close).getAsBoolean();
        verify(tasks).start(anyString(), any());
        verifyNoInteractions(announce);
    }


    @Test
    @DisplayName("카드를 닫은 뒤 이어 가는 일을 맡기지 못하면 브라우저 자리를 놓기 전에 카드를 되돌린다")
    void givesCardBackBeforeReleasingSeat() {
        when(loginTurns.hold(OWNER.id(), ORIGIN_ID)).thenReturn(Optional.of(HOLD));
        when(close.getAsBoolean()).thenReturn(true);
        doThrow(new IllegalStateException("shutdown")).when(tasks).start(anyString(), any());
        Runnable reopen = mock(Runnable.class);

        assertThatThrownBy(() -> continuation.resume(new LoginContinuationRequest(OWNER, CONVERSATION_ID, ORIGIN_ID, "이어서", close, CARD,
            new GiveBack(reopen, "다시 눌러 주세요.")))).isInstanceOf(IllegalStateException.class);

        var order = inOrder(reopen, loginTurns, turns);
        order.verify(reopen).run();
        order.verify(loginTurns).release(OWNER.id(), HOLD);
        order.verify(turns).close(handle);
        assertThat(admissions).as("배포 입장권").hasValue(0);
    }


    @Test
    @DisplayName("미룬 이어 가기 가운데 그사이 카드가 닫힌 것은 건너뛰고 다음 것을 연다")
    void skipsDeferredContinuationWhoseCardClosed() {
        when(turns.open(OWNER.id(), CONVERSATION_ID))
            .thenThrow(new ApiException(ErrorCode.CONVERSATION_BUSY, "busy"))
            .thenThrow(new ApiException(ErrorCode.CONVERSATION_BUSY, "busy"))
            .thenReturn(handle);
        when(turns.markOf(CONVERSATION_ID)).thenReturn(new TurnMark(true, null));
        BooleanSupplier otherClose = mock(BooleanSupplier.class);
        when(otherClose.getAsBoolean()).thenReturn(true);
        Runnable announce = mock(Runnable.class);
        LoginContinuationRequest other = new LoginContinuationRequest(
            OWNER, CONVERSATION_ID, 6L, HandoffNeed.LOGIN.doneFor("다른 쇼핑", false), otherClose);
        continuation.resumeWhenIdle(login(HandoffNeed.LOGIN), announce);
        continuation.resumeWhenIdle(other, announce);

        assertThat(continuation.start(CONVERSATION_ID)).isTrue();

        verify(close).getAsBoolean();
        verify(otherClose).getAsBoolean();
        verify(tasks).start(anyString(), any());
        assertThat(continuation.conversations()).isEmpty();
        verifyNoInteractions(announce);
    }


    private LoginContinuationRequest login(HandoffNeed need) {
        return new LoginContinuationRequest(
            OWNER, CONVERSATION_ID, ORIGIN_ID, need.doneFor("네이버 쇼핑", false), close);
    }
}
