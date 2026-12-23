package com.bifos.assistant.connector.handoff.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.infra.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.browser.login.infra.BrowserSavedLoginRepository;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.dto.BrowserTurnGranted;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.BrowserQueuedApprovals;
import com.bifos.assistant.browser.lock.application.BrowserScreenLifecycle;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.action.application.ReloginNotices;
import com.bifos.assistant.connector.action.application.SavedLoginAlerts;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorApprovalResume;
import com.bifos.assistant.connector.approval.application.dto.CheckoutLoginStopped;
import com.bifos.assistant.connector.approval.application.dto.ReloggedResume;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.context.ApplicationEventPublisher;

/**
 * 승인한 주문서 채우기가 로그인에서 멈춘 뒤의 다시 로그인과 이어 가기가 그 승인 실행의 브라우저 차례를 쥐는지 실제 차례 줄과 승인 줄로 본다. 실행 안의 커밋 뒤 사건은
 * {@code enter} 의 길 안에서 {@link CheckoutRelogins#onStopped} 를 부르는 것으로 흉내 낸다. 규칙은 browser-lock 설계의 「승인 실행 뒤의 다시 로그인」 이다.
 */
class CheckoutReloginTurnTest {
    private static final Long OWNER = 7L;
    private static final UUID ACTION = UUID.randomUUID();
    private static final String KEY = BrowserTurnKeys.action(ACTION);

    private final TestClock clock = new TestClock();
    private final TrackingBackgroundTasks tasks = new TrackingBackgroundTasks();
    private final ConnectorHandoffRepository actions = mock(ConnectorHandoffRepository.class);
    private final BrowserRelogin relogin = mock(BrowserRelogin.class);
    private final ConnectorApprovalResume resumes = mock(ConnectorApprovalResume.class);
    private BrowserQueuedApprovals approvals;
    private HandoffRelogins relogins;
    private final Set<String> gone = ConcurrentHashMap.newKeySet();


    @Test
    @DisplayName("실행 안에서 로그인에 멈추면 다시 로그인과 이어 가기가 그 실행의 차례를 쥔 채 돌고, 그동안 다른 일은 차례를 받지 못하며, 끝나야 차례를 놓는다")
    void reloginAndResumeHoldApprovalTurn() throws InterruptedException {
        BrowserTurns turns = turns();
        CheckoutRelogins checkout = checkout(turns);
        CountDownLatch relogging = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<String> seen = new CopyOnWriteArrayList<>();
        when(relogin.attempt(OWNER, "TAB1", 11L, false)).thenAnswer(call -> {
            relogging.countDown();
            release.await(5, TimeUnit.SECONDS);
            return new Relogin(ReloginOutcome.DONE, null, false, "naver.com", LoginStep.DONE, null, null);
        });
        when(resumes.resumeRelogged(OWNER, ACTION)).thenAnswer(call -> {
            seen.add(turns.holder(OWNER).orElse(""));
            return ReloggedResume.STARTED;
        });

        approvals.enter(OWNER, KEY, () -> {
            checkout.onStopped(new CheckoutLoginStopped(ACTION, OWNER, true));
            return true;
        }, () -> {
        });

        assertThat(relogging.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(turns.holder(OWNER)).as("다시 로그인하는 동안 승인 열쇠가 차례를 쥔다").contains(KEY);
        assertThat(turns.request(OWNER, "turn:other", null, false).granted()).as("다른 일은 차례를 받지 못한다").isFalse();
        release.countDown();
        tasks.awaitIdle(Duration.ofSeconds(5));

        assertThat(seen).as("이어 가기도 그 차례 안에서 한다").containsExactly(KEY);
        assertThat(turns.holder(OWNER)).as("모두 끝나면 승인 열쇠는 차례를 놓는다").isNotEqualTo(Optional.of(KEY));
    }


    @Test
    @DisplayName("이어 가던 일이 다시 로그인 화면에서 멈추면 두 번째 다시 로그인과 이어 가기도 같은 차례 안에서 돌고, 끝나면 진행 중 표시가 남지 않는다")
    void secondStopStaysInTurn() throws InterruptedException {
        BrowserTurns turns = turns();
        CheckoutRelogins checkout = checkout(turns);
        List<String> attempts = new CopyOnWriteArrayList<>();
        List<String> resumed = new CopyOnWriteArrayList<>();
        when(relogin.attempt(OWNER, "TAB1", 11L, false)).thenAnswer(call -> {
            attempts.add(turns.holder(OWNER).orElse(""));
            return new Relogin(ReloginOutcome.DONE, null, false, "naver.com", LoginStep.DONE, null, null);
        });
        when(resumes.resumeRelogged(OWNER, ACTION)).thenAnswer(call -> {
            resumed.add(turns.holder(OWNER).orElse(""));
            if (resumed.size() == 1) {
                // 이어 간 실행이 다시 로그인 화면에서 멈춰 커밋 뒤 사건이 다시 온다
                checkout.onStopped(new CheckoutLoginStopped(ACTION, OWNER, true));
            }
            return ReloggedResume.STARTED;
        });

        approvals.enter(OWNER, KEY, () -> {
            checkout.onStopped(new CheckoutLoginStopped(ACTION, OWNER, true));
            return true;
        }, () -> {
        });
        tasks.awaitIdle(Duration.ofSeconds(5));

        assertThat(attempts).containsExactly(KEY, KEY);
        assertThat(resumed).containsExactly(KEY, KEY);
        assertThat(relogins.running(ACTION)).isFalse();
        assertThat(turns.holder(OWNER)).isNotEqualTo(Optional.of(KEY));
    }


    @Test
    @DisplayName("이어 가기 도구가 부른 일의 차례에서 멈추면 승인 열쇠로 줄에 서고, 그 일이 끝나 차례가 오면 승인 차례 안에서 다시 로그인하고 이어 간다")
    void stopOutsideApprovalTurnQueuesApprovalKey() throws InterruptedException {
        BrowserTurns turns = turns();
        CheckoutRelogins checkout = checkout(turns);
        List<String> attempts = new CopyOnWriteArrayList<>();
        when(relogin.attempt(OWNER, "TAB1", 11L, false)).thenAnswer(call -> {
            attempts.add(turns.holder(OWNER).orElse(""));
            return new Relogin(ReloginOutcome.DONE, null, false, "naver.com", LoginStep.DONE, null, null);
        });
        when(resumes.resumeRelogged(OWNER, ACTION)).thenReturn(ReloggedResume.STARTED);
        assertThat(turns.request(OWNER, "turn:caller", null, false).granted()).isTrue();

        checkout.onStopped(new CheckoutLoginStopped(ACTION, OWNER, true));
        tasks.awaitIdle(Duration.ofSeconds(5));
        assertThat(attempts).as("부른 일이 차례를 쥔 동안은 기다린다").isEmpty();
        assertThat(relogins.running(ACTION)).isTrue();

        gone.add("turn:caller");
        turns.refresh(OWNER);
        tasks.awaitIdle(Duration.ofSeconds(5));

        assertThat(attempts).containsExactly(KEY);
        assertThat(relogins.running(ACTION)).isFalse();
    }


    private BrowserTurns turns() {
        clock.set(Instant.parse("2026-12-08T00:00:00Z"));
        BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
        when(charge.known(anyLong())).thenReturn(Optional.of(HumanCharge.NOBODY));
        when(charge.read(anyLong())).thenReturn(HumanCharge.NOBODY);
        BrowserTurnHolders holders = mock(BrowserTurnHolders.class);
        when(holders.state(anyLong(), anyString(), any())).thenAnswer(call -> {
            String key = call.getArgument(1);
            if (gone.contains(key)) {
                return HolderState.GONE;
            }
            return key.startsWith("action:") && !approvals.active(OWNER, key) ? HolderState.GONE : HolderState.ACTIVE;
        });
        var properties = LiveProperties.fixed(BrowserTurnProperties.class, new BrowserTurnProperties(Duration.ofMillis(300),
            Duration.ofMinutes(5), Duration.ofMinutes(1), Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofSeconds(15)));
        // 차례를 받은 사건은 실제처럼 승인 줄이 듣는다
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        doAnswer(call -> {
            if (call.getArgument(0) instanceof BrowserTurnGranted granted) {
                approvals.onGranted(granted);
            }
            return null;
        }).when(events).publishEvent(any(Object.class));
        BrowserTurns turns = new BrowserTurns(charge, holders, events, properties, clock, Mockito.mock(BrowserScreenLifecycle.class));
        approvals = new BrowserQueuedApprovals(turns, new BrowserTurnSeats(turns), tasks, properties, clock);
        return turns;
    }


    private CheckoutRelogins checkout(BrowserTurns turns) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.publicId()).thenReturn(ACTION);
        when(action.userId()).thenReturn(OWNER);
        when(action.conversationId()).thenReturn(30L);
        when(action.originExecutionId()).thenReturn(11L);
        when(action.status()).thenReturn(ActionStatus.WAITING);
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(actions.findByPublicId(ACTION)).thenReturn(Optional.of(action));
        when(relogin.possible(OWNER)).thenReturn(true);
        SubtaskExecutionRepository subtasks = mock(SubtaskExecutionRepository.class);
        when(subtasks.findSubtaskId(anyLong())).thenReturn(null);
        relogins = new HandoffRelogins(actions, mock(ConnectorHandoffs.class), relogin, mock(BrowserLogins.class),
            mock(SavedLoginAlerts.class), mock(ConversationNotices.class), new ReloginNotices(new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class))), mock(HandoffLoginContinuation.class),
            mock(AppUserRepository.class), subtasks, tasks, Clock.systemUTC());
        ConnectorApprovalBrowser browser = new ConnectorApprovalBrowser(mock(ConnectorActionRepository.class), mock(ConnectorCatalogCache.class),
            mock(UserBrowserService.class), mock(BrowserOwnership.class), approvals, clock, mock(UserBrowserRevival.class));
        return new CheckoutRelogins(actions, mock(ConnectorHandoffs.class), relogins, relogin, mock(BrowserLogins.class), mock(SavedLoginAlerts.class),
            mock(ConversationNotices.class), new ReloginNotices(new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class))), resumes, tasks, browser);
    }
}
