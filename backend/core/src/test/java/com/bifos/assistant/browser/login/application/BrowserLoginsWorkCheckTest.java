package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.browser.login.application.dto.EndCheckVerdict;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * 판단이 끝이라고 본 카드가 작업 탭 확인을 거쳐야 끝이 되고, 작업 탭 확인이 거절되면 같은 화면에서 작업 탭을 되풀이해 열지 않는지 본다(설계 「PR8 로그인
 * 끝」). 운영에서 마침 요청이 1.7초마다 되풀이되며 거절마다 작업 탭이 사이트를 다시 열던 결함의 회귀 테스트다.
 */
@DisplayName("카드 로그인 끝의 작업 탭 확인")
class BrowserLoginsWorkCheckTest {

    private static final Long OWNER = 7L;
    private static final String START = "https://login.example.com/login";
    private static final LoginScreenDigest SCREEN = new LoginScreenDigest(START, "로그인", 1, List.of(),
        List.of(new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호")), List.of());

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final LoginElements elements = mock(LoginElements.class);
    private final LoginEndCheck endCheck = mock(LoginEndCheck.class);
    private Instant now = Instant.parse("2026-12-14T00:00:00Z");
    private BrowserLogins logins;
    private LoginApprovals approvals;
    private CardLoginFinish finish;
    private final Logger finishLog = (Logger)LoggerFactory.getLogger(CardLoginFinish.class);
    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();


    @BeforeEach
    void setUp() {
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> now);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        LoginCards cards = BrowserLoginsTest.cards(driver, mock(SavedLogins.class), new LoginWaits(driver, clock));
        LoginJudging judging = new LoginJudging(elements, new LoginJudge(run -> Optional.of("{\"login\": true, \"stage\": \"done\"}")), cards,
            JudgeDoubles.NOW, endCheck, JudgeDoubles.accountPicks(), mock(BrowserLoginDriver.class), clock);
        logins = new BrowserLogins(driver, judging, new LoginFill(driver, judging), mock(LoginSubmitWatch.class), mock(LoginKeepRecords.class), cards,
            BrowserLoginsTest.passthroughSteps(), clock);
        when(elements.digest(OWNER, "T1")).thenReturn(Optional.of(SCREEN));
        when(endCheck.card(any(), any())).thenReturn(EndCheckVerdict.DONE);
        when(driver.close(anyLong(), anyString(), anySet())).thenReturn(true);
        approvals = new LoginApprovals(logins, elements, judging, driver, mock(SavedLoginFill.class), BrowserLoginsTest.passthroughSteps(), cards,
            JudgeDoubles.accountPicks(), mock(BrowserRelogin.class), clock);
        finish = new CardLoginFinish(logins, judging, new LoginWaits(mock(BrowserLoginDriver.class), clock));
        logged.start();
        finishLog.addAppender(logged);
    }


    @AfterEach
    void tearDown() {
        finishLog.detachAppender(logged);
    }


    /** 제출 뒤 승인을 기다리는 로그인 탭 기록을 그 넘기기에 등록한다. */
    private LoginEntry adopted(UUID key) {
        LoginEntry entry = submittedEntry();
        logins.adopt(key, OWNER, new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "example.com", LoginStep.SETTLED,
            entry.progress, entry.tab, List.of()));
        LoginEntry registered = logins.entry(OWNER, key).orElseThrow();
        registered.judgeOrigin = 11L;
        registered.submits = 1;
        return registered;
    }


    /** 마침 거절의 INFO 로그 줄이다. */
    private List<String> refusals() {
        return logged.list.stream().filter(event -> event.getLevel() == Level.INFO).map(ILoggingEvent::getFormattedMessage)
            .filter(line -> line.startsWith("card login finish refused")).toList();
    }


    /** 값을 넣고 제출한 뒤의 로그인 탭 진행 기록이다. 멈춘 탭에서 연 로그인이라 작업 탭 확인을 거친다. */
    private static LoginEntry submittedEntry() {
        LoginEntry entry = new LoginEntry(OWNER, Instant.parse("2026-12-14T00:00:00Z"));
        entry.judgeOrigin = 11L;
        entry.site = "example.com";
        entry.tab = new LoginTab("T1", "login.example.com", () -> {
        }, START, "STUCK");
        entry.progress = new LoginForm.Progress("login.example.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"), false);
        entry.submits = 1;
        return entry;
    }


    private static Judged settledJudged(LoginEntry entry) {
        return new Judged(LoginStep.SETTLED, new LoginForm(START, 2, false, List.of()), entry.progress, true);
    }


    @Test
    @DisplayName("넣은 뒤 판단과 끝 확인이 끝이라고 봐도 작업 탭에 로그인 화면이 남으면 끝 안내 대신 승인 기다림을 돌려준다")
    void judgedEndWaitsWhenWorkTabStillAsksLogin() {
        when(driver.resumeWork(anyLong(), any())).thenReturn(false);
        LoginEntry entry = submittedEntry();

        LoginCardState state = logins.applied(entry, settledJudged(entry));

        assertThat(state.step()).isEqualTo(LoginStep.SETTLED);
        assertThat(entry.finished).isFalse();
        assertThat(entry.step).isEqualTo(LoginStep.SETTLED);
        verify(driver).resumeWork(OWNER, entry.tab);
    }


    @Test
    @DisplayName("넣은 뒤 판단과 끝 확인이 끝이라고 보고 작업 탭도 로그인 화면을 지났으면 끝이다")
    void judgedEndFinishesWhenWorkTabPasses() {
        when(driver.resumeWork(anyLong(), any())).thenReturn(true);
        LoginEntry entry = submittedEntry();

        LoginCardState state = logins.applied(entry, settledJudged(entry));

        assertThat(state.step()).isEqualTo(LoginStep.DONE);
        assertThat(entry.finished).isTrue();
    }


    @Test
    @DisplayName("카드 읽기가 거절된 작업 탭 확인을 같은 화면에서 되풀이하지 않고, 1분이 지나거나 누르기 차례가 오르면 다시 보며, 사람이 누른 마침은 늘 한 번 본다")
    void refusedWorkCheckIsNotRepeatedOnTheSameScreen() {
        when(driver.resumeWork(anyLong(), any())).thenReturn(false);
        when(driver.judge(anyLong(), any(), any())).thenAnswer(call -> settledJudged(submittedEntry()));
        LoginEntry entry = submittedEntry();
        logins.applied(entry, settledJudged(entry));
        now = now.plusSeconds(2);
        logins.viewTab(entry, OWNER);
        logins.viewTab(entry, OWNER);
        verify(driver, times(1)).resumeWork(OWNER, entry.tab);

        now = now.plus(BrowserLogins.WORK_RECHECK);
        logins.viewTab(entry, OWNER);
        verify(driver, times(2)).resumeWork(OWNER, entry.tab);

        // 사람이 휴대폰에서 승인한 뒤 「로그인을 마쳤어요」 를 누르면 로그인 탭 화면이 그대로여도 작업 탭을 다시 본다
        assertThat(logins.confirmApproval(entry)).isFalse();
        verify(driver, times(3)).resumeWork(OWNER, entry.tab);
        assertThat(entry.step).isEqualTo(LoginStep.SETTLED);
    }


    @Test
    @DisplayName("작업 탭 확인을 거절당한 화면이 그대로면 카드를 다시 읽어도 작업 탭을 열지 않는다")
    void viewAfterRefusalDoesNotReopenWorkTab() {
        when(driver.resumeWork(anyLong(), any())).thenReturn(false);
        LoginEntry entry = submittedEntry();
        logins.applied(entry, settledJudged(entry));
        verify(driver, times(1)).resumeWork(OWNER, entry.tab);

        now = now.plus(Duration.ofSeconds(5));
        when(driver.judge(anyLong(), any(), any())).thenReturn(settledJudged(entry));
        LoginCardState again = logins.viewTab(entry, OWNER);

        assertThat(again.step()).isEqualTo(LoginStep.SETTLED);
        verify(driver, times(1)).resumeWork(OWNER, entry.tab);
        verify(driver, never()).reload(anyLong(), anyString());
    }


    @Test
    @DisplayName("승인 화면의 카드 단추를 누른 뒤 판단과 끝 확인이 끝이라고 봐도 작업 탭에 로그인 화면이 남으면 끝으로 두지 않는다")
    void pressedEndWaitsWhenWorkTabStillAsksLogin() {
        when(driver.resumeWork(anyLong(), any())).thenReturn(false);
        UUID key = UUID.randomUUID();
        LoginEntry entry = adopted(key);
        LoginScreenDigest.Element approve = new LoginScreenDigest.Element(2, "button", "button", "", "승인 요청");
        LoginScreenDigest.Doc doc = new LoginScreenDigest.Doc(null, 1);
        entry.actions.put("a1", new LoginEntry.Pick(approve, doc, false, List.of()));
        when(elements.press(OWNER, entry.tab, doc, approve)).thenReturn(true);
        when(driver.settle(anyLong(), any(), any())).thenAnswer(call -> settledJudged(entry));

        approvals.action(OWNER, key, null, "a1");

        verify(driver, times(1)).resumeWork(OWNER, entry.tab);
        assertThat(entry.finished).isFalse();
        assertThat(entry.step).as("끝 안내 대신 승인 기다림이라 마침 확인이 작업 탭을 본다").isEqualTo(LoginStep.SETTLED);
        assertThat(entry.pendingApproval()).isTrue();
    }


    @Test
    @DisplayName("휴대폰 승인으로 화면이 바뀌어 카드 단추 누르기를 건너뛴 뒤 판단과 끝 확인이 끝이라고 봐도 작업 탭에 로그인 화면이 남으면 끝으로 두지 않는다")
    void skippedPressEndWaitsWhenWorkTabStillAsksLogin() {
        when(driver.resumeWork(anyLong(), any())).thenReturn(false);
        UUID key = UUID.randomUUID();
        LoginEntry entry = adopted(key);
        LoginScreenDigest.Element approve = new LoginScreenDigest.Element(2, "button", "button", "", "승인 요청");
        LoginScreenDigest.Doc doc = new LoginScreenDigest.Doc(null, 1);
        entry.actions.put("a1", new LoginEntry.Pick(approve, doc, false, List.of()));
        when(elements.press(OWNER, entry.tab, doc, approve)).thenReturn(false);

        LoginCardState state = approvals.action(OWNER, key, null, "a1");

        verify(driver, times(1)).resumeWork(OWNER, entry.tab);
        assertThat(state.step()).as("끝 안내를 보이지 않는다").isNotEqualTo(LoginStep.DONE);
        assertThat(entry.finished).isFalse();
        assertThat(entry.step).as("끝 안내 대신 승인 기다림이라 마침 확인이 작업 탭을 본다").isEqualTo(LoginStep.SETTLED);
        assertThat(entry.pendingApproval()).isTrue();
    }


    @Test
    @DisplayName("카드 읽기 한 번 안에서 작업 탭 확인이 거절되면 그 사이 화면 판단이 바뀌어도 작업 탭을 두 번 열지 않는다")
    void viewTabChecksWorkTabOncePerRequest() {
        when(driver.resumeWork(anyLong(), any())).thenReturn(false);
        LoginEntry entry = submittedEntry();
        // 로그인 탭의 판정이 바로 끝이라 판단 전에 한 번 보고, 판단이 카드에 화면을 보인 뒤 다시 끝을 본다
        when(driver.judge(anyLong(), any(), any())).thenReturn(new Judged(LoginStep.DONE, new LoginForm(START, 2, false, List.of()), entry.progress));
        logins.viewTab(entry, OWNER);
        // 1분이 지나 판단 전의 끝 판정이 작업 탭을 한 번 본다. 그 뒤 판단이 화면을 보여 거절 열쇠가 바뀌어도 같은 요청에서 다시 열지 않는다
        now = now.plus(BrowserLogins.WORK_RECHECK).plusSeconds(1);
        clearInvocations(driver);

        LoginCardState state = logins.viewTab(entry, OWNER);

        verify(driver, times(1)).resumeWork(OWNER, entry.tab);
        assertThat(state.step()).isEqualTo(LoginStep.SETTLED);
        assertThat(entry.finished).isFalse();
    }


    @Test
    @DisplayName("마침 요청 안의 카드 읽기가 이미 작업 탭을 보고 거절했으면 마침은 작업 탭을 다시 열지 않고 거절하며 까닭을 INFO 로그로 남긴다")
    void finishDoesNotReopenWorkTabCheckedByViewInSameRequest() {
        when(driver.resumeWork(anyLong(), any())).thenReturn(false);
        UUID key = UUID.randomUUID();
        LoginEntry entry = adopted(key);
        when(driver.judge(anyLong(), any(), any())).thenAnswer(call -> settledJudged(entry));
        // 처음 본 화면은 1초 뒤에 판단을 마친다
        logins.view(OWNER, key, "STUCK", 11L);
        verify(driver, never()).resumeWork(anyLong(), any());
        now = now.plusSeconds(1);

        assertThatThrownBy(() -> finish.confirmApproval(OWNER, key, "STUCK", 11L)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_NOT_DONE));

        verify(driver, times(1)).resumeWork(OWNER, entry.tab);
        assertThat(refusals()).containsExactly("card login finish refused site=example.com reason=work tab step=SETTLED");
    }


    @Test
    @DisplayName("1분 안에 같은 화면에서 거절된 작업 탭 확인이 있어도 사람이 누른 마침은 작업 탭을 한 번 다시 본다")
    void pressedFinishChecksWorkTabAgainAfterRefusal() {
        when(driver.resumeWork(anyLong(), any())).thenReturn(false);
        UUID key = UUID.randomUUID();
        LoginEntry entry = adopted(key);
        logins.applied(entry, settledJudged(entry));
        verify(driver, times(1)).resumeWork(OWNER, entry.tab);
        now = now.plusSeconds(2);

        // 휴대폰에서 승인을 마쳐 작업 탭이 로그인 화면을 지났다
        when(driver.resumeWork(anyLong(), any())).thenReturn(true);
        finish.confirmApproval(OWNER, key, null, null);

        verify(driver, times(2)).resumeWork(OWNER, entry.tab);
        assertThat(entry.finished).isTrue();
        assertThat(refusals()).isEmpty();
    }
}
