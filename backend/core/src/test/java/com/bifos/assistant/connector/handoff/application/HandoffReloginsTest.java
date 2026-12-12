package com.bifos.assistant.connector.handoff.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.BrowserLogins;
import java.util.List;
import org.mockito.InOrder;
import com.bifos.assistant.browser.login.application.dto.ReloginTry;
import com.bifos.assistant.connector.action.application.ReloginNotices;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.SavedLoginAlerts;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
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
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 플러그인의 로그인 넘기기를 저장한 로그인으로 다시 로그인한 결과마다 넘기기, 카드, 알림, 이어 가는 turn 이 맞는지 본다(docs/features/browser/in-chat-login/design.md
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
    private final HandoffLoginContinuation continuation = mock(HandoffLoginContinuation.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final SubtaskExecutionRepository subtaskExecutions = mock(SubtaskExecutionRepository.class);
    private final TrackingBackgroundTasks tasks = new TrackingBackgroundTasks();
    private final HandoffRelogins relogins = new HandoffRelogins(actions, handoffs, relogin, logins, alerts, notices, new ReloginNotices(), continuation, users,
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
        verify(continuation, never()).resumeWhenIdle(any(), any());
        assertThat(relogins.hidden(HANDOFF)).isFalse();
        assertThat(relogins.running(HANDOFF)).isFalse();
    }


    @Test
    @DisplayName("저장한 제공자로 바로 로그인하면 그 제공자 계정으로 로그인했다는 줄을, 넘어간 뒤 카드로 가면 넘어간 줄을 남긴 뒤 카드를 띄운다")
    void directLoginNotices() {
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenReturn(new Relogin(ReloginOutcome.DONE, null, false, "naver.com", LoginStep.DONE, null, null,
            List.of(new ReloginTry("google.com", "Google", ReloginTry.Result.DONE))));
        assertThat(relogins.run(action, true, Instant.now())).isTrue();
        verify(notices).post(CONVERSATION, "Google 계정으로 네이버에 로그인했어요.");

        Relogin stopped = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.SETTLED, null, null,
            List.of(new ReloginTry("google.com", "Google", ReloginTry.Result.NEXT), ReloginTry.siteValues(ReloginTry.Result.STOP)));
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenReturn(stopped);
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        relogins.run(action, true, Instant.now());

        InOrder order = inOrder(notices, handoffs);
        order.verify(notices).post(CONVERSATION, "Google로 로그인하지 못해 네이버 아이디로 다시 해 볼게요.");
        order.verify(handoffs).announce(action);
    }


    @Test
    @DisplayName("다시 로그인이 끝내 사이트 거부나 글 없이 돌아온 화면을 남기면 그 까닭의 알림 줄을 남긴 뒤 카드가 로그인 탭을 이어받는다")
    void rejectedAndReturnedLeaveNoticeLine() {
        LoginTab tab = new LoginTab("LOGIN", "nid.naver.com", () -> {
        });
        LoginForm.Progress progress = new LoginForm.Progress("nid.naver.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("password"), false);
        Relogin rejected = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.SITE_REJECTED, false, "naver.com", LoginStep.REJECTED, progress, tab);
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenReturn(rejected);

        assertThat(relogins.run(action, true, Instant.now())).isFalse();

        InOrder order = inOrder(notices, logins);
        order.verify(notices).post(CONVERSATION, "네이버 사이트가 로그인을 받지 않았어요. 화면에서 직접 로그인해 주세요");
        order.verify(logins).adopt(HANDOFF, OWNER, rejected);
        verify(handoffs).announce(action);

        Relogin returned = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.SILENT_RETURN, false, "naver.com", LoginStep.RETURNED, progress, tab);
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenReturn(returned);
        relogins.run(action, true, Instant.now());

        verify(notices).post(CONVERSATION, "네이버 로그인이 되지 않았어요(사이트가 까닭을 보이지 않았어요). 카드에서 다시 해 보거나 화면에서 직접 로그인해 주세요");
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
        assertThat(relogins.cardShown(action)).as("카드가 떠 있어 fos-ctx 에 login_card 로 답한다").isTrue();
    }


    @Test
    @DisplayName("상한을 넘기면 카드를 relogging 으로 띄우고, 뒤에서 마치면 대기 메시지 없이 카드가 있던 답을 잇는 이어 가는 turn 을 열며 그때 넘기기를 DONE 으로 닫고 알림 줄을 남긴다")
    void overLimitContinuesWithoutUserMessage() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenAnswer(ignored -> {
            release.await(5, TimeUnit.SECONDS);
            return done();
        });
        AtomicReference<LoginContinuationRequest> opened = new AtomicReference<>();
        when(continuation.resumeWhenIdle(any(), any())).thenAnswer(invocation -> {
            LoginContinuationRequest got = invocation.getArgument(0);
            opened.set(got);
            return got.close().getAsBoolean();
        });

        assertThat(relogins.run(action, true, Instant.now().minus(Duration.ofSeconds(30)))).isFalse();

        verify(handoffs).changed(action);
        assertThat(relogins.hidden(HANDOFF)).isFalse();
        assertThat(relogins.running(HANDOFF)).isTrue();
        // 카드는 다시 로그인 중이라는 안내로 떠 있다. 비서는 카드를 가리키고, 뒤에서 마치면 이어 가는 turn 이 온다(설계 PR3 결과 표의 PR8a3 개정)
        assertThat(relogins.cardShown(action)).isTrue();
        release.countDown();
        tasks.awaitIdle(Duration.ofSeconds(5));
        verify(handoffs).close(action, false, HandoffOutcome.DONE);
        verify(notices).post(CONVERSATION, "저장한 로그인으로 네이버에 다시 로그인했어요.");
        assertThat(opened.get().conversationId()).isEqualTo(CONVERSATION);
        assertThat(opened.get().originExecutionId()).as("카드를 띄운 turn 의 답을 잇는다").isEqualTo(11L);
        assertThat(opened.get().text()).isEqualTo(HandoffRelogins.RELOGGED_MESSAGE).startsWith("[다시 로그인]");
        verify(handoffs, never()).announce(any());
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
        verify(continuation, never()).resumeWhenIdle(any(), any());
        verify(continuation, never()).resume(any());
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
        assertThat(relogins.cardShown(action)).as("닫힌 넘기기는 카드가 없어 login_card 로 답하지 않는다").isFalse();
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
    @DisplayName("뒤늦게 마쳤는데 이어 가는 turn 을 열 수 없으면(배포 중) 넘기기를 닫지 않고 카드와 알림을 낸다")
    void continuationRefusedKeepsCard() throws Exception {
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenReturn(done());
        when(continuation.resumeWhenIdle(any(), any())).thenThrow(new ApiException(ErrorCode.SERVICE_UPDATING, "updating"));

        assertThat(relogins.run(action, false, Instant.now())).isFalse();
        tasks.awaitIdle(Duration.ofSeconds(5));

        verify(handoffs, never()).close(any(), anyBoolean(), any());
        verify(handoffs).announce(action);
        verify(notices, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("대화가 바빠 미룬 이어 가기가 끝내 열리지 못하면 넘기기를 닫지 않고 카드와 알림을 낸다")
    void deferredContinuationFailureKeepsCard() throws Exception {
        when(relogin.attempt(OWNER, "TAB1", 11L)).thenReturn(done());
        when(continuation.resumeWhenIdle(any(), any())).thenAnswer(invocation -> {
            Runnable onClosed = invocation.getArgument(1);
            onClosed.run();
            return true;
        });

        assertThat(relogins.run(action, false, Instant.now())).isFalse();
        tasks.awaitIdle(Duration.ofSeconds(5));

        verify(handoffs, never()).close(any(), anyBoolean(), any());
        verify(handoffs).announce(action);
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
