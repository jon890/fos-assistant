package com.bifos.assistant.connector.handoff.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.BrowserLoginDriver;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.LoginApprovals;
import com.bifos.assistant.browser.login.application.LoginCardFollow;
import com.bifos.assistant.browser.login.application.LoginWaits;
import com.bifos.assistant.browser.login.application.ProviderLogins;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.HandoffLoginDisplays;
import com.bifos.assistant.connector.action.application.HandoffOpenings;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.LogCapture;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.user.infra.AppUserRepository;
import ch.qos.logback.classic.Level;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 원격 화면의 「다 했어요」 를 거절하지 않고 한 번만 처리하는지 본다(docs/features/browser/in-chat-login/design.md 의 「다 했어요를 한 번만 처리한다」).
 */
@DisplayName("로그인 카드의 「다 했어요」")
class HandoffLoginDoneTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private static final Long CONVERSATION = 30L;
    private static final UUID HANDOFF = UUID.randomUUID();
    private static final LoginCardState DONE = new LoginCardState("example.com", "예시", LoginStep.DONE, List.of(), null, null);
    private static final LoginCardState FINISHING = DONE.asWorking(LoginCardMarks.REQUEST).withHint(LoginCardMarks.CHECKING);

    private final ConnectorHandoffRepository actions = mock(ConnectorHandoffRepository.class);
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final ReloginGate gate = mock(ReloginGate.class);
    private final HandoffLoginTurns turns = mock(HandoffLoginTurns.class);
    private final HandoffOpenings openings = mock(HandoffOpenings.class);
    private final HandoffLoginDisplays displays = mock(HandoffLoginDisplays.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final HandoffLogins api = new HandoffLogins(actions, logins, gate, mock(HandoffRelogins.class), mock(LoginApprovals.class),
        mock(ProviderLogins.class), turns, mock(SimpleAuths.class), new LoginWaits(mock(BrowserLoginDriver.class), Clock.systemUTC()),
        mock(LoginCardFollow.class), mock(HandoffButtons.class), openings, mock(ConversationNotices.class), mock(AppUserRepository.class),
        transactions, new TrackingBackgroundTasks(), cardKeys(), displays);
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final CountDownLatch judging = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final AtomicInteger finishes = new AtomicInteger();


    @BeforeEach
    void setUp() {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.userId()).thenReturn(OWNER.id());
        when(action.conversationId()).thenReturn(CONVERSATION);
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        when(gate.enterCard(anyLong())).thenReturn(true);
        when(turns.touched(any())).thenReturn(true);
        when(displays.decorate(any(), any(), any())).thenAnswer(call -> call.getArgument(2));
        doAnswer(call -> {
            call.<Consumer<TransactionStatus>>getArgument(0).accept(null);
            return null;
        }).when(transactions).executeWithoutResult(any());
        when(logins.finishing(browser(OWNER.id()), HANDOFF)).thenReturn(FINISHING);
        when(logins.done(browser(OWNER.id()), HANDOFF)).thenAnswer(call -> {
            finishes.incrementAndGet();
            judging.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return DONE;
        });
    }


    @AfterEach
    void tearDown() {
        release.countDown();
        pool.shutdownNow();
    }


    @Test
    @DisplayName("마침이 도는 동안 한 번 더 누르면 거절하지 않고 같은 답을 기다리며, 마침은 한 번만 돈다")
    void secondPressJoinsTheRunningFinish() throws Exception {
        Future<LoginCardState> first = pool.submit(() -> api.done(OWNER, CONVERSATION, HANDOFF, Duration.ofSeconds(10)));
        assertThat(judging.await(5, TimeUnit.SECONDS)).isTrue();

        // 도는 마침에 붙은 요청만 상한 0 에서 확인하는 중을 받는다. 새로 시작했다면 마침이 두 번 돈다
        assertThat(api.done(OWNER, CONVERSATION, HANDOFF, Duration.ZERO)).isEqualTo(FINISHING);
        AtomicReference<LoginCardState> second = new AtomicReference<>();
        Thread press = Thread.ofPlatform().start(() -> second.set(api.done(OWNER, CONVERSATION, HANDOFF, Duration.ofSeconds(10))));
        while (press.getState() != Thread.State.TIMED_WAITING) {
            Thread.onSpinWait();
        }
        assertThat(first.isDone()).isFalse();
        release.countDown();
        press.join(5000);

        assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(DONE);
        assertThat(second.get()).isEqualTo(DONE);
        assertThat(finishes).hasValue(1);
    }


    @Test
    @DisplayName("상한 안에 끝나지 않으면 오류 대신 확인하는 중이고 카드 읽기도 확인하는 중이며, 끝나면 다시 누르지 않아도 넘기기를 마친다")
    void slowFinishKeepsCheckingAndThenContinues() throws Exception {
        LoginCardState waiting = api.done(OWNER, CONVERSATION, HANDOFF, Duration.ofMillis(50));

        assertThat(waiting.step()).isEqualTo(LoginStep.WORKING);
        assertThat(waiting.hint()).isEqualTo(LoginCardMarks.CHECKING);
        assertThat(judging.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(api.view(OWNER, CONVERSATION, HANDOFF)).isEqualTo(FINISHING);
        verify(turns, never()).confirmed(any(), any());

        release.countDown();

        verify(turns, timeout(5000)).confirmed(HANDOFF, OWNER.id());
        assertThat(finishes).hasValue(1);
    }


    @Test
    @DisplayName("마침이 실패하면 같은 오류를 돌려주고 자리를 비워 다시 누를 수 있다")
    void failedFinishCanBePressedAgain() {
        doThrow(new ApiException(ErrorCode.INTERNAL_ERROR, "unreadable")).doReturn(DONE).when(logins).done(browser(OWNER.id()), HANDOFF);

        assertThatThrownBy(() -> api.done(OWNER, CONVERSATION, HANDOFF, Duration.ofSeconds(5)))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INTERNAL_ERROR));
        assertThat(api.done(OWNER, CONVERSATION, HANDOFF, Duration.ofSeconds(5))).isEqualTo(DONE);
    }


    /** 상한 안에 끝나지 않은 마침이 뒤에 {@code late} 로 끝난다. 안내 표시를 남길 때 카드 읽기가 보던 카드를 돌려준다. */
    private AtomicReference<LoginCardState> finishLate(Supplier<LoginCardState> late) {
        doAnswer(call -> {
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return late.get();
        }).when(logins).done(browser(OWNER.id()), HANDOFF);
        AtomicReference<LoginCardState> seenAtMark = new AtomicReference<>();
        doAnswer(call -> {
            seenAtMark.set(api.view(OWNER, CONVERSATION, HANDOFF));
            return null;
        }).when(logins).markNotDone(browser(OWNER.id()), HANDOFF);
        assertThat(api.done(OWNER, CONVERSATION, HANDOFF, Duration.ofMillis(50))).isEqualTo(FINISHING);
        release.countDown();
        return seenAtMark;
    }


    @Test
    @DisplayName("상한을 넘긴 마침이 로그인이 안 된 것으로 끝나면 확인하는 중이 풀리기 전에 카드에 안내를 남기고 알림을 다시 내며, 넘기기를 닫지 않는다")
    void lateNotDoneNotifiesAgain() {
        AtomicReference<LoginCardState> seenAtMark = finishLate(
            () -> new LoginCardState("example.com", "예시", LoginStep.CREDENTIALS, List.of("username", "password"), null, null));

        verify(openings, timeout(5000)).renotify(any(), any());
        assertThat(seenAtMark.get()).isEqualTo(FINISHING);
        verify(turns, never()).confirmed(any(), any());
    }


    @Test
    @DisplayName("상한을 넘긴 마침이 실패로 끝나도 카드에 안내를 남기고 알림을 다시 내며, 로그에는 오류 종류만 남긴다")
    void lateFailureNotifiesAgain() {
        try (LogCapture logs = LogCapture.of(HandoffLogins.class, Level.DEBUG)) {
            finishLate(() -> {
                throw new ApiException(ErrorCode.INTERNAL_ERROR, "화면 글 비밀");
            });

            verify(openings, timeout(5000)).renotify(any(), any());
            verify(logins).markNotDone(browser(OWNER.id()), HANDOFF);
            assertThat(String.join("\n", logs.messages(Level.WARN))).contains("INTERNAL_ERROR").doesNotContain("화면 글 비밀");
        }
    }


    @Test
    @DisplayName("상한을 넘긴 마침이 값을 다시 넣어 달라는 끝이면 알림은 다시 내되 로그인이 안 됐다는 안내는 남기지 않고 넘기기를 닫지 않는다")
    void lateReenterNotifiesWithoutHint() {
        finishLate(() -> new LoginCardState("example.com", "예시", LoginStep.DONE, List.of("username", "password"), "reenter", null));

        verify(openings, timeout(5000)).renotify(any(), any());
        verify(logins, never()).markNotDone(any(), any());
        verify(turns, never()).confirmed(any(), any());
    }
}
