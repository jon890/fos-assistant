package com.bifos.assistant.connector.handoff.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.SavedLoginAlerts;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 플러그인의 로그인 넘기기를 저장한 로그인으로 다시 로그인한 결과마다 넘기기, 카드, 알림, 대기 메시지가 맞는지 본다(docs/features/browser/in-chat-login/design.md
 * 의 「PR3 같은 실행 안에서 이어 가기」, 스펙 REQ4, REQ5). 다시 로그인과 넘기기 저장은 대역이다.
 */
@DisplayName("플러그인 넘기기의 다시 로그인")
class HandoffReloginsTest {

    private static final Long OWNER = 7L;
    private static final Long CONVERSATION = 30L;
    private static final UUID HANDOFF = UUID.randomUUID();

    private final ConnectorHandoffRepository actions = mock(ConnectorHandoffRepository.class);
    private final ConnectorHandoffs handoffs = mock(ConnectorHandoffs.class);
    private final BrowserRelogin relogin = mock(BrowserRelogin.class);
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final SavedLoginAlerts alerts = mock(SavedLoginAlerts.class);
    private final ConversationNotices notices = mock(ConversationNotices.class);
    private final PendingMessageService pending = mock(PendingMessageService.class);
    private final HandoffLoginContinuation continuation = mock(HandoffLoginContinuation.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final SubtaskExecutionRepository subtaskExecutions = mock(SubtaskExecutionRepository.class);
    private final TrackingBackgroundTasks tasks = new TrackingBackgroundTasks();
    private final HandoffRelogins relogins = new HandoffRelogins(actions, handoffs, relogin, logins, alerts, notices, pending, continuation, users,
        subtaskExecutions, tasks, Clock.systemUTC());
    private ConnectorAction action;


    @BeforeEach
    void setUp() {
        action = mock(ConnectorAction.class);
        when(action.publicId()).thenReturn(HANDOFF);
        when(action.userId()).thenReturn(OWNER);
        when(action.conversationId()).thenReturn(CONVERSATION);
        when(action.originExecutionId()).thenReturn(11L);
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        when(relogin.possible(OWNER)).thenReturn(true);
        // 하위 작업 밖 실행의 넘기기다. 감싼 Long 을 돌려주는 mock 의 기본값은 0 이라 null 을 정해 둔다
        when(subtaskExecutions.findSubtaskId(anyLong())).thenReturn(null);
        when(handoffs.close(eq(action), eq(false), any())).thenReturn(true);
        when(users.findById(OWNER)).thenReturn(Optional.of(AppUser.of("owner@example.com", "주인", 1L, UserRole.MEMBER)));
    }


    private static Relogin done() {
        return new Relogin(ReloginOutcome.DONE, null, false, "naver.com", LoginStep.DONE, null, null);
    }


    @Test
    @DisplayName("상한 안에 다시 로그인을 마치면 넘기기를 RELOGGED 로 닫고 알림 줄을 남기며 카드와 알림은 내지 않는다")
    void reloggedInTime() {
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenReturn(done());

        assertThat(relogins.run(action, true, Instant.now())).isTrue();

        verify(handoffs).close(action, false, HandoffOutcome.RELOGGED);
        verify(notices).post(CONVERSATION, "저장한 로그인으로 네이버에 다시 로그인했어요.");
        verify(handoffs, never()).announce(any());
        verify(handoffs, never()).changed(any());
        verify(pending, never()).enqueue(any(), any(), anyString());
        assertThat(relogins.hidden(HANDOFF)).isFalse();
        assertThat(relogins.running(HANDOFF)).isFalse();
    }


    @Test
    @DisplayName("휴대폰 승인을 기다리면 relogged 가 아니고 카드가 로그인 탭을 이어받으며 미룬 알림을 내고 성공 알림 줄은 없다")
    void settledHandsTabToCard() {
        LoginTab tab = new LoginTab("LOGIN", "nid.naver.com", () -> {
        });
        Relogin settled = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.SETTLED,
            new LoginForm.Progress("nid.naver.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("password"), false), tab);
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenReturn(settled);

        assertThat(relogins.run(action, true, Instant.now())).isFalse();

        verify(logins).adopt(HANDOFF, OWNER, settled);
        verify(handoffs).announce(action);
        verify(handoffs, never()).close(any(), anyBoolean(), any());
        verify(notices, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("상한을 넘기면 카드를 relogging 으로 띄우고, 뒤에서 마치면 넘기기를 DONE 으로 닫고 정해 둔 글을 대기 메시지로 넣는다")
    void overLimitContinuesWithPendingMessage() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenAnswer(ignored -> {
            release.await(5, TimeUnit.SECONDS);
            return done();
        });

        assertThat(relogins.run(action, true, Instant.now().minus(Duration.ofSeconds(30)))).isFalse();

        verify(handoffs).changed(action);
        assertThat(relogins.hidden(HANDOFF)).isFalse();
        assertThat(relogins.running(HANDOFF)).isTrue();
        release.countDown();
        tasks.awaitIdle(Duration.ofSeconds(5));
        verify(handoffs).close(action, false, HandoffOutcome.DONE);
        verify(pending).enqueue(any(CurrentUser.class), eq(CONVERSATION), eq(HandoffRelogins.RELOGGED_MESSAGE));
        assertThat(HandoffRelogins.RELOGGED_MESSAGE).startsWith("[다시 로그인]");
        assertThat(relogins.running(HANDOFF)).isFalse();
    }


    @Test
    @DisplayName("하위 작업 실행의 넘기기를 뒤에서 다시 로그인하면 대기 메시지와 서버 이어 가기 없이 DONE 으로 닫고 알림 줄만 남긴다")
    void subtaskReloggedLaterClosesWithoutPendingMessage() throws Exception {
        when(subtaskExecutions.findSubtaskId(11L)).thenReturn(5L);
        CountDownLatch release = new CountDownLatch(1);
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenAnswer(ignored -> {
            release.await(5, TimeUnit.SECONDS);
            return done();
        });

        assertThat(relogins.run(action, true, Instant.now().minus(Duration.ofSeconds(30)))).isFalse();
        release.countDown();
        tasks.awaitIdle(Duration.ofSeconds(5));

        verify(handoffs).close(action, false, HandoffOutcome.DONE);
        verify(notices).post(CONVERSATION, "저장한 로그인으로 네이버에 다시 로그인했어요.");
        verify(pending, never()).enqueue(any(), any(), anyString());
        verify(continuation, never()).resume(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("기다리지 않는 옛 fos-ctx 의 알림은 바로 돌아가고 뒤에서 다시 로그인하며, 막은 꺼내기는 알리고 카드를 띄운다")
    void oldFosCtxRunsInBackground() throws Exception {
        Relogin blocked = Relogin.blocked("naver.com", SavedLoginReason.NOT_LOGIN_PAGE, true);
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenReturn(blocked);

        assertThat(relogins.run(action, false, Instant.now())).isFalse();
        tasks.awaitIdle(Duration.ofSeconds(5));

        verify(alerts).blocked(OWNER, blocked);
        verify(handoffs).announce(action);
        verify(handoffs, never()).close(any(), anyBoolean(), any());
    }


    @Test
    @DisplayName("쓸 수 있는 저장한 로그인이 없거나 확인하지 못하면 시도하지 않고 바로 카드와 알림을 낸다")
    void noSavedLoginAnnouncesNow() {
        when(relogin.possible(OWNER)).thenReturn(false).thenThrow(new IllegalStateException("db"));

        assertThat(relogins.run(action, true, Instant.now())).isFalse();
        // 확인하다 실패해도 미룬 알림과 카드를 낸다
        assertThat(relogins.run(action, true, Instant.now())).isFalse();

        verify(handoffs, times(2)).announce(action);
        verify(relogin, never()).attempt(anyLong(), anyString(), any());
        assertThat(relogins.running(HANDOFF)).isFalse();
    }


    @Test
    @DisplayName("다시 로그인하는 사이 넘기기가 닫혔으면 남은 로그인 탭을 닫고 아무것도 내지 않는다")
    void closedMeanwhileDiscards() {
        Relogin wrong = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.WRONG_PASSWORD, false, "naver.com", LoginStep.WRONG, null,
            new LoginTab("LOGIN", "nid.naver.com", () -> {
            }));
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenReturn(wrong);
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.empty());

        assertThat(relogins.run(action, true, Instant.now())).isFalse();

        verify(relogin).discard(OWNER, wrong);
        verify(logins, never()).adopt(any(), any(), any());
        verify(handoffs, never()).announce(any());
    }


    @Test
    @DisplayName("결과를 처리하다 예외가 나면 카드에 넘기지 못한 로그인 탭을 닫는다")
    void settleFailureDiscardsTab() {
        Relogin settled = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.SETTLED, null,
            new LoginTab("LOGIN", "nid.naver.com", () -> {
            }));
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenReturn(settled);
        when(actions.findByPublicId(HANDOFF)).thenThrow(new IllegalStateException("db"));

        assertThat(relogins.run(action, true, Instant.now())).isFalse();

        verify(relogin).discard(OWNER, settled);
        verify(logins, never()).adopt(any(), any(), any());
        assertThat(relogins.running(HANDOFF)).isFalse();
    }


    @Test
    @DisplayName("읽기 전용 대화에서 뒤늦게 마쳤는데 도는 turn 이 있어 이어 가지 못하면 넘기기를 닫지 않고 카드와 알림을 낸다")
    void readOnlyConversationBusyKeepsCard() throws Exception {
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenReturn(done());
        when(continuation.requiresServerResume(any(), eq(CONVERSATION))).thenReturn(true);
        when(continuation.resume(any(), eq(CONVERSATION), any(), any(), any())).thenThrow(new ApiException(ErrorCode.CONVERSATION_BUSY, "busy"));

        assertThat(relogins.run(action, false, Instant.now())).isFalse();
        tasks.awaitIdle(Duration.ofSeconds(5));

        verify(handoffs, never()).close(any(), anyBoolean(), any());
        verify(handoffs).announce(action);
        verify(notices, never()).post(anyLong(), anyString());
        verify(pending, never()).enqueue(any(), any(), anyString());
    }


    @Test
    @DisplayName("뒤늦게 마쳤는데 대기 줄이 가득 차 이어 갈 메시지를 넣지 못하면 넘기기를 닫지 않고 카드와 알림을 낸다")
    void pendingQueueFullKeepsCard() throws Exception {
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenReturn(done());
        when(pending.enqueue(any(), eq(CONVERSATION), anyString())).thenThrow(new ApiException(ErrorCode.PENDING_QUEUE_FULL, "full"));

        assertThat(relogins.run(action, false, Instant.now())).isFalse();
        tasks.awaitIdle(Duration.ofSeconds(5));

        verify(handoffs, never()).close(any(), anyBoolean(), any());
        verify(handoffs).announce(action);
        verify(notices, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("성공 알림 줄을 남기지 못해도 넘기기를 닫았으면 relogged 로 답한다")
    void noticeFailureKeepsRelogged() {
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenReturn(done());
        doThrow(new IllegalStateException("db")).when(notices).post(anyLong(), anyString());

        assertThat(relogins.run(action, true, Instant.now())).isTrue();

        verify(handoffs).close(action, false, HandoffOutcome.RELOGGED);
    }
}
