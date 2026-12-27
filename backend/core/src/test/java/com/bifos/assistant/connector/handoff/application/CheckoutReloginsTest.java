package com.bifos.assistant.connector.handoff.application;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.action.application.SavedLoginAlerts;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.approval.application.ConnectorApprovalResume;
import com.bifos.assistant.connector.approval.application.dto.CheckoutLoginStopped;
import com.bifos.assistant.connector.approval.application.dto.ReloggedResume;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 승인한 주문서 채우기가 로그인 화면에서 멈췄을 때 다시 로그인한 결과마다 이어 가기, 카드, 미룬 알림이 맞는지 본다(docs/features/browser/in-chat-login/design.md
 * 의 「PR3 승인한 주문서 채우기」, 스펙 REQ5). 다시 로그인과 이어 가기는 대역이다.
 */
@DisplayName("승인한 주문서 채우기의 다시 로그인")
class CheckoutReloginsTest {

    private static final Long OWNER = 7L;
    private static final Long CONVERSATION = 30L;
    private static final UUID ACTION = UUID.randomUUID();

    private final ConnectorHandoffRepository actions = mock(ConnectorHandoffRepository.class);
    private final ConnectorHandoffs handoffs = mock(ConnectorHandoffs.class);
    private final BrowserRelogin relogin = mock(BrowserRelogin.class);
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final SavedLoginAlerts alerts = mock(SavedLoginAlerts.class);
    private final ConnectorApprovalResume resumes = mock(ConnectorApprovalResume.class);
    private final TrackingBackgroundTasks tasks = new TrackingBackgroundTasks();
    private final HandoffRelogins relogins = new HandoffRelogins(actions, handoffs, relogin, logins, alerts,
        mock(HandoffLoginContinuation.class), mock(AppUserRepository.class),
        nonSubtask(), tasks, Clock.systemUTC(), cardKeys());
    private final CheckoutRelogins checkout = new CheckoutRelogins(actions, handoffs, relogins, relogin, logins, alerts, resumes, tasks, heldBrowser(), cardKeys());
    private ConnectorAction action;


    /** 하위 작업 밖 실행이다. 감싼 Long 을 돌려주는 mock 의 기본값은 0 이라 null 을 정해 둔다. */
    private static SubtaskExecutionRepository nonSubtask() {
        SubtaskExecutionRepository repository = mock(SubtaskExecutionRepository.class);
        when(repository.findSubtaskId(anyLong())).thenReturn(null);
        return repository;
    }


    @BeforeEach
    void setUp() {
        action = mock(ConnectorAction.class);
        when(action.publicId()).thenReturn(ACTION);
        when(action.userId()).thenReturn(OWNER);
        when(action.conversationId()).thenReturn(CONVERSATION);
        when(action.originExecutionId()).thenReturn(11L);
        when(action.status()).thenReturn(ActionStatus.WAITING);
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(actions.findByPublicId(ACTION)).thenReturn(Optional.of(action));
        when(relogin.possible(OWNER)).thenReturn(true);
        when(resumes.resumeRelogged(OWNER, ACTION)).thenReturn(ReloggedResume.STARTED);
    }


    private void stop() throws InterruptedException {
        checkout.onStopped(new CheckoutLoginStopped(ACTION, OWNER, true));
        tasks.awaitIdle(Duration.ofSeconds(5));
    }


    private static Relogin done() {
        return new Relogin(ReloginOutcome.DONE, null, false, "naver.com", LoginStep.DONE, null, null);
    }


    private static LoginTab loginTab() {
        return new LoginTab("LOGIN", "nid.naver.com", () -> {
        });
    }


    @Test
    @DisplayName("다시 로그인을 마치면 같은 승인으로 이어 가고 미룬 넘기기 알림은 내지 않는다")
    void doneResumesSameApproval() throws InterruptedException {
        when(relogin.attempt(browser(OWNER), "TAB1", 11L, false)).thenReturn(done());

        stop();

        verify(resumes).resumeRelogged(OWNER, ACTION);
        verify(handoffs, never()).announceCheckout(any(), anyBoolean());
        verify(logins, never()).adopt(any(), any(), any());
        assertThat(relogins.running(ACTION)).isFalse();
    }


    @Test
    @DisplayName("다시 로그인을 시작한 뒤 카드의 일을 다시 읽지 못해도 카드가 남은 로그인 탭을 이어받는다")
    void adoptsWithoutReadingTheWorkAgain() throws InterruptedException {
        CardBrowserKeys once = mock(CardBrowserKeys.class);
        when(once.of(action)).thenReturn(browser(OWNER)).thenThrow(new IllegalStateException("db"));
        CheckoutRelogins checking = new CheckoutRelogins(actions, handoffs, relogins, relogin, logins, alerts, resumes, tasks, heldBrowser(), once);
        Relogin code = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.CODE, null, loginTab());
        when(relogin.attempt(browser(OWNER), "TAB1", 11L, false)).thenReturn(code);

        checking.onStopped(new CheckoutLoginStopped(ACTION, OWNER, true));
        tasks.awaitIdle(Duration.ofSeconds(5));

        verify(logins).adopt(ACTION, browser(OWNER), code);
        verify(handoffs).announceCheckout(action, true);
    }


    @Test
    @DisplayName("이어 가기 도구가 이미 전한 기다림은 카드로 넘길 때 다시 전하지 않는다")
    void toolDeliveredWaitingIsNotRedelivered() throws InterruptedException {
        when(relogin.possible(OWNER)).thenReturn(false);

        checkout.onStopped(new CheckoutLoginStopped(ACTION, OWNER, false));
        tasks.awaitIdle(Duration.ofSeconds(5));

        verify(handoffs).announceCheckout(action, false);
    }


    @Test
    @DisplayName("다시 로그인하는 동안 카드는 relogging 이고 이어 가기가 끝나면 풀린다")
    void runningWhileRelogging() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        when(relogin.attempt(browser(OWNER), "TAB1", 11L, false)).thenAnswer(ignored -> {
            release.await(5, TimeUnit.SECONDS);
            return done();
        });

        checkout.onStopped(new CheckoutLoginStopped(ACTION, OWNER, true));

        assertThat(relogins.running(ACTION)).isTrue();
        release.countDown();
        tasks.awaitIdle(Duration.ofSeconds(5));
        assertThat(relogins.running(ACTION)).isFalse();
    }


    @Test
    @DisplayName("승인 실행이 차례를 쥔 채 멈췄으면 다시 로그인을 그 차례 안으로 넘기고, 차례 안이 아니면 이어 가기는 줄에 서서 한다")
    void reloginKeepsApprovalTurn() throws InterruptedException {
        ConnectorApprovalBrowser browser = mock(ConnectorApprovalBrowser.class);
        when(browser.continueInTurn(eq(OWNER), eq(ACTION), anyString(), any())).thenAnswer(call -> {
            tasks.start("in-turn", (Runnable)call.getArgument(3));
            return true;
        });
        when(browser.inTurn(eq(OWNER), eq(ACTION), any())).thenReturn(Optional.empty());
        CheckoutRelogins inTurn = new CheckoutRelogins(actions, handoffs, relogins, relogin, logins, alerts, resumes,
            tasks, browser, cardKeys());
        when(relogin.attempt(browser(OWNER), "TAB1", 11L, false)).thenReturn(done());

        inTurn.onStopped(new CheckoutLoginStopped(ACTION, OWNER, true));
        tasks.awaitIdle(Duration.ofSeconds(5));

        verify(browser).continueInTurn(eq(OWNER), eq(ACTION), anyString(), any());
        verify(browser).inTurn(eq(OWNER), eq(ACTION), any());
        verify(resumes, never()).resumeRelogged(OWNER, ACTION);
    }


    @Test
    @DisplayName("다시 로그인 진행 중 표시는 겹쳐 건 수를 세어, 두 번 걸고 한 번 풀면 아직 진행 중이고 모두 풀어야 끝난다")
    void trackCountsOverlaps() {
        UUID card = UUID.randomUUID();
        relogins.track(card);
        relogins.track(card);
        relogins.untrack(card);
        assertThat(relogins.running(card)).isTrue();
        relogins.untrack(card);
        assertThat(relogins.running(card)).isFalse();
    }


    @Test
    @DisplayName("저장한 로그인이 없어 바로 카드로 넘겨도 진행 중 표시는 한 번만 풀려 남은 표시가 없다")
    void announceReleasesOnce() throws InterruptedException {
        when(relogin.possible(OWNER)).thenReturn(false);
        relogins.track(ACTION);

        stop();

        assertThat(relogins.running(ACTION)).as("먼저 건 다른 표시는 그대로다").isTrue();
        relogins.untrack(ACTION);
        assertThat(relogins.running(ACTION)).isFalse();
    }


    @Test
    @DisplayName("다시 로그인을 마쳤어도 이어 가지 못하고 기다림이 남으면 미룬 카드와 알림을 낸다")
    void keptWaitingAnnounces() throws InterruptedException {
        when(relogin.attempt(browser(OWNER), "TAB1", 11L, false)).thenReturn(done());
        when(resumes.resumeRelogged(OWNER, ACTION)).thenReturn(ReloggedResume.KEPT);

        stop();

        verify(handoffs).announceCheckout(action, true);
    }


    @Test
    @DisplayName("기다림을 끝냈으면 끝낸 결과가 자동 turn 으로 가므로 넘기기 알림을 내지 않는다")
    void endedDoesNotAnnounce() throws InterruptedException {
        when(relogin.attempt(browser(OWNER), "TAB1", 11L, false)).thenReturn(done());
        when(resumes.resumeRelogged(OWNER, ACTION)).thenReturn(ReloggedResume.ENDED);

        stop();

        verify(handoffs, never()).announceCheckout(any(), anyBoolean());
    }


    @Test
    @DisplayName("휴대폰 승인을 기다리면 이어 가지 않고 카드가 로그인 탭을 이어받으며 미룬 알림을 낸다")
    void settledHandsTabToCard() throws InterruptedException {
        Relogin settled = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.HUMAN, null,
            loginTab());
        when(relogin.attempt(browser(OWNER), "TAB1", 11L, false)).thenReturn(settled);

        stop();

        verify(logins).adopt(ACTION, browser(OWNER), settled);
        verify(handoffs).announceCheckout(action, true);
        verify(resumes, never()).resumeRelogged(any(), any());
        assertThat(relogins.running(ACTION)).isFalse();
    }


    @Test
    @DisplayName("막은 꺼내기는 알리고 카드를 띄운다")
    void blockedAlertsAndAnnounces() throws InterruptedException {
        Relogin blocked = Relogin.blocked("naver.com", SavedLoginReason.NOT_LOGIN_PAGE, true);
        when(relogin.attempt(browser(OWNER), "TAB1", 11L, false)).thenReturn(blocked);

        stop();

        verify(alerts).blocked(OWNER, blocked);
        verify(handoffs).announceCheckout(action, true);
        verify(resumes, never()).resumeRelogged(any(), any());
    }


    @Test
    @DisplayName("쓸 수 있는 저장한 로그인이 없으면 시도하지 않고 바로 카드와 알림을 낸다")
    void noSavedLoginAnnouncesNow() throws InterruptedException {
        when(relogin.possible(OWNER)).thenReturn(false);

        stop();

        verify(relogin, never()).attempt(any(), anyString(), any(), anyBoolean());
        verify(handoffs).announceCheckout(action, true);
        assertThat(relogins.running(ACTION)).isFalse();
    }


    @Test
    @DisplayName("다시 로그인하는 사이 사람이 넘기기를 닫았으면 남은 로그인 탭만 닫고 이어 가지 않는다")
    void closedMeanwhileDiscards() throws InterruptedException {
        Relogin wrong = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.WRONG_PASSWORD, false, "naver.com", LoginStep.WRONG, null,
            loginTab());
        when(relogin.attempt(browser(OWNER), "TAB1", 11L, false)).thenReturn(wrong);
        when(actions.findByPublicId(ACTION)).thenReturn(Optional.of(action), Optional.empty());

        stop();

        verify(relogin).discard(browser(OWNER), wrong);
        verify(logins, never()).adopt(any(), any(), any());
        verify(handoffs, never()).announceCheckout(any(), anyBoolean());
        verify(resumes, never()).resumeRelogged(any(), any());
    }


    @Test
    @DisplayName("다시 로그인하는 사이 일정이 기다림을 끝냈으면 끝낸 결과를 다시 전하고, 도구가 이미 전한 줄은 건드리지 않는다")
    void endedMeanwhileRedelivers() throws InterruptedException {
        ConnectorAction ended = mock(ConnectorAction.class);
        when(ended.status()).thenReturn(ActionStatus.FAILED);
        when(ended.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(relogin.attempt(browser(OWNER), "TAB1", 11L, false)).thenReturn(done());
        when(actions.findByPublicId(ACTION)).thenReturn(Optional.of(action), Optional.of(ended));

        stop();

        verify(handoffs).redeliverEnded(ended);
        verify(resumes, never()).resumeRelogged(any(), any());
        verify(handoffs, never()).announceCheckout(any(), anyBoolean());

        when(actions.findByPublicId(ACTION)).thenReturn(Optional.of(ended));
        checkout.onStopped(new CheckoutLoginStopped(ACTION, OWNER, false));
        tasks.awaitIdle(Duration.ofSeconds(5));
        verify(handoffs, times(1)).redeliverEnded(any());
    }


    @Test
    @DisplayName("이어 가기 직전에 일정이 기다림을 끝내 이어 가지 못했으면 끝낸 결과를 다시 전한다")
    void endedBeforeResumeRedelivers() throws InterruptedException {
        ConnectorAction ended = mock(ConnectorAction.class);
        when(ended.status()).thenReturn(ActionStatus.FAILED);
        when(ended.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(relogin.attempt(browser(OWNER), "TAB1", 11L, false)).thenReturn(done());
        when(resumes.resumeRelogged(OWNER, ACTION)).thenReturn(ReloggedResume.KEPT);
        when(actions.findByPublicId(ACTION)).thenReturn(Optional.of(action), Optional.of(action), Optional.of(ended));

        stop();

        verify(handoffs).redeliverEnded(ended);
        verify(handoffs, never()).announceCheckout(any(), anyBoolean());
        assertThat(relogins.running(ACTION)).isFalse();
    }


    @Test
    @DisplayName("이어 가다 예외가 나도 기다림이 남았으면 카드와 알림을 낸다")
    void resumeFailureAnnounces() throws InterruptedException {
        when(relogin.attempt(browser(OWNER), "TAB1", 11L, false)).thenReturn(done());
        when(resumes.resumeRelogged(OWNER, ACTION)).thenThrow(new IllegalStateException("db"));

        stop();

        verify(handoffs).announceCheckout(action, true);
        assertThat(relogins.running(ACTION)).isFalse();
    }


    /** 이 테스트는 다시 로그인 뒤 이어 가기의 결과만 본다. 브라우저 차례 줄을 거치지 않도록 사람이 쥔 것으로 둔다. */
    /** 다시 로그인과 이어 가기가 승인 실행의 차례 안에서 도는 승인 브라우저다. 넘긴 일을 뒤에서 돌리고, 이어 가기를 그대로 부른다. */
    private ConnectorApprovalBrowser heldBrowser() {
        ConnectorApprovalBrowser browser = mock(ConnectorApprovalBrowser.class);
        when(browser.inOwnTurn(any(), any())).thenReturn(true);
        when(browser.continueInTurn(any(), any(), anyString(), any())).thenAnswer(call -> {
            tasks.start(call.getArgument(2), (Runnable)call.getArgument(3));
            return true;
        });
        return browser;
    }
}
