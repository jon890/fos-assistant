package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.ReloginTry;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.ReloginOrder;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.browser.login.infra.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.browser.login.infra.BrowserSavedLoginRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 저장한 간편 로그인 제공자 하나로 한 시도가 사람 없이 누르는 단추의 경계를 지키고, 결과를 다음 방식으로 넘어갈지 멈출지로 나누는지 본다(docs/features/
 * browser/in-chat-login/design.md 의 「PR9 저장한 방식으로 바로 로그인」, 「PR9 동의와 계정 고르기」, 스펙 REQ26, REQ30). 운전기와 단추 누르기는 대역이다.
 */
@DisplayName("저장한 제공자로 한 번 해 보기")
class ProviderReloginTest {

    private static final Long OWNER = 7L;
    private static final String STUCK = "STUCK";
    private static final LoginMethod.Option GOOGLE = new LoginMethod.Option("Google", "Google로 계속", "google.com");

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final ProviderSteps steps = mock(ProviderSteps.class);
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final SavedLoginFill fill = mock(SavedLoginFill.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final ProviderRelogin relogin = new ProviderRelogin(driver, steps, logins, fill, saved,
        new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class)));
    private final AtomicInteger started = new AtomicInteger();
    private final LoginTab loginTab = new LoginTab("LOGIN", "www.linkedin.com", () -> {
    });
    private LoginEntry entry;


    @BeforeEach
    void setUp() {
        entry = new LoginEntry(browser(OWNER), Instant.parse("2026-12-08T00:00:00Z"));
        entry.site = "linkedin.com";
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.of(loginTab));
        when(driver.progress(any(), anyString(), any(), anyDouble(), anySet())).thenReturn(LoginForm.Progress.FRESH);
        LoginMethod remembered = LoginMethod.provider(GOOGLE.label(), GOOGLE.name(), GOOGLE.site(), List.of()).confirmedByUser();
        when(saved.rows(eq(OWNER), any())).thenReturn(Map.of("linkedin.com", new ReloginOrder.Row(true, false, remembered, 0)));
    }


    private Relogin attempt() {
        return relogin.attempt(entry, STUCK, GOOGLE, started::incrementAndGet);
    }


    /** 단추를 누른 뒤의 판정이다. 계정 로그인 탭에 저장값을 넣은 뒤의 판단이 막힘이면 {@code blocked} 다. */
    private void pressed(LoginStep step, boolean blocked) {
        pressed(step, blocked, false);
    }


    /** {@code submitted} 면 계정 화면에 비밀번호를 이미 제출한 판정을 돌려준다. */
    private void pressed(LoginStep step, boolean blocked, boolean submitted) {
        doAnswer(call -> {
            LoginEntry seen = call.getArgument(0);
            seen.provider = new ProviderStage(GOOGLE, List.of(GOOGLE), 1, false);
            seen.provider.account = new LoginTab("POPUP", "accounts.google.com", () -> {
            });
            LoginJudgment judgment = mock(LoginJudgment.class);
            when(judgment.blocked()).thenReturn(blocked);
            seen.shown = new JudgeSlot.Result(judgment, mock(LoginScreenDigest.class), Instant.parse("2026-12-08T00:00:00Z"));
            seen.shownTab = "POPUP";
            return Optional.of(new Judged(step, null, LoginForm.Progress.FRESH, submitted));
        }).when(steps).press(any(), eq(GOOGLE), any(), anyBoolean(), anyBoolean());
    }


    @Test
    @DisplayName("새 로그인 탭의 최상위가 그 사이트의 등록 도메인 밖이면 제공자 단추를 누르지 않고 막는다")
    void otherTopDomainIsNotPressed() {
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.of(new LoginTab("LOGIN", "accounts.google.com", () -> {
        })));

        Relogin result = attempt();

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.BLOCKED);
        assertThat(result.tries()).singleElement().extracting(ReloginTry::result).isEqualTo(ReloginTry.Result.STOP);
        verify(steps, never()).press(any(), any(), any(), anyBoolean(), anyBoolean());
        verify(logins).discard(entry);
    }


    @Test
    @DisplayName("로그인 탭을 여는 사이 사이트 스위치가 꺼졌으면 누르지 않는다")
    void siteSwitchTurnedOff() {
        when(saved.rows(eq(OWNER), any())).thenReturn(Map.of("linkedin.com", new ReloginOrder.Row(false, false, null, 0)));

        Relogin result = attempt();

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        verify(steps, never()).press(any(), any(), any(), anyBoolean(), anyBoolean());
    }


    @Test
    @DisplayName("로그인 탭을 여는 사이 사이트의 방식이 바뀌면 이전 제공자 단추를 누르지 않는다")
    void rememberedMethodChanged() {
        when(saved.rows(eq(OWNER), any())).thenReturn(Map.of("linkedin.com", new ReloginOrder.Row(true, true, LoginMethod.site(), 0)));

        Relogin result = attempt();

        assertThat(result.outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        assertThat(result.tries()).isEmpty();
        verify(steps, never()).press(any(), any(), any(), anyBoolean(), anyBoolean());
        verify(logins).discard(entry);
    }


    @Test
    @DisplayName("그 방식의 단추를 찾지 못하면 다음 방식으로 넘어가고 method_missing 을 남긴다")
    void missingButtonGoesNext() {
        when(steps.press(any(), eq(GOOGLE), any(), anyBoolean(), anyBoolean())).thenReturn(Optional.empty());

        Relogin result = attempt();

        assertThat(result.next()).isTrue();
        assertThat(result.tab()).isNull();
        assertThat(started).hasValue(1);
        verify(fill).record(OWNER, "linkedin.com", SavedLoginEvent.FAILED, SavedLoginReason.METHOD_MISSING);
    }


    @Test
    @DisplayName("사람이 카드의 화면을 열어 간편 로그인 단추를 누르지 않았으면, 사이트의 로그인 실패로 적지 않고 다음 방식도 해 보지 않는다")
    void openedScreenIsNotMissingButton() {
        when(steps.press(any(), eq(GOOGLE), any(), anyBoolean(), anyBoolean())).thenAnswer(call -> {
            entry.taken = () -> true;
            return Optional.empty();
        });

        Relogin result = attempt();

        assertThat(result.done()).isFalse();
        assertThat(result.next()).isFalse();
        assertThat(result.tab()).isNull();
        verify(logins).discard(entry);
        assertThat(result.reason()).as("카드로 넘기는 까닭").isEqualTo(SavedLoginReason.NEEDS_HUMAN);
        verify(fill, never()).record(any(), any(), any(), any());
    }


    @Test
    @DisplayName("단추를 누른 뒤 사람이 카드의 화면을 열어 멈췄으면 실패로 적지 않고, 인증번호 화면까지 갔으면 사람이 할 단계라고 적는다")
    void openedScreenAfterPressIsNotFailure() {
        entry.taken = () -> true;
        pressed(LoginStep.CREDENTIALS, false);

        assertThat(attempt().reason()).isEqualTo(SavedLoginReason.NEEDS_HUMAN);
        verify(fill, never()).record(any(), any(), any(), any());

        pressed(LoginStep.CODE, false);
        attempt();
        verify(fill).record(OWNER, "linkedin.com", SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN);
    }


    @Test
    @DisplayName("간편 로그인의 계정 화면에 비밀번호를 이미 제출한 뒤 사람이 화면을 열었으면 전처럼 실패로 적는다")
    void openedScreenAfterAccountSubmitIsRecorded() {
        entry.taken = () -> true;
        pressed(LoginStep.UNKNOWN, false, true);

        attempt();

        verify(fill).record(OWNER, "linkedin.com", SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN);
    }


    @Test
    @DisplayName("끝나면 사이트 줄의 제공자 방식과 사용 기록을 갱신하고 켠 사이트를 적은 뒤 탭을 닫는다")
    void doneRemembersProvider() {
        pressed(LoginStep.DONE, false);

        Relogin result = attempt();

        assertThat(result.done()).isTrue();
        assertThat(result.tries()).singleElement().satisfies(each -> {
            assertThat(each.provider()).isEqualTo("google.com");
            assertThat(each.providerName()).isEqualTo("Google");
            assertThat(each.result()).isEqualTo(ReloginTry.Result.DONE);
        });
        verify(saved).rememberProvider(eq(OWNER), eq("linkedin.com"), eq("www.linkedin.com"), any());
        verify(fill).record(OWNER, "linkedin.com", SavedLoginEvent.USED, null);
        var order = inOrder(fill, logins);
        order.verify(fill).reportKept(entry);
        order.verify(logins).discard(entry);
    }


    @Test
    @DisplayName("제공자 쪽이 틀렸다는 화면이거나 값을 넣은 뒤 판단이 제공자의 막힘이면 다음 방식이고, 그 밖의 끝나지 않은 화면(동의, 계정 고르기, 승인)은 멈춘다")
    void wrongOrBlockedGoesNextOthersStop() {
        pressed(LoginStep.WRONG, false);
        assertThat(attempt().next()).isTrue();

        pressed(LoginStep.UNKNOWN, true);
        assertThat(attempt().next()).isTrue();

        pressed(LoginStep.UNKNOWN, false);
        Relogin stopped = attempt();
        assertThat(stopped.next()).isFalse();
        assertThat(stopped.tab()).isSameAs(loginTab);
        assertThat(stopped.tries()).singleElement().extracting(ReloginTry::result).isEqualTo(ReloginTry.Result.STOP);

        verify(saved, never()).rememberProvider(any(), any(), any(), any());
        verify(fill, never()).reportKept(any());
    }


    @Test
    @DisplayName("값을 넣지 않은 계정 탭의 판단은 멈춘 탭의 옛 판단이라 막힘으로 보지 않고 멈춘다")
    void staleJudgmentIsNotBlocked() {
        pressed(LoginStep.CREDENTIALS, true);
        doAnswer(call -> {
            LoginEntry seen = call.getArgument(0);
            seen.provider = new ProviderStage(GOOGLE, List.of(GOOGLE), 1, false);
            seen.provider.account = new LoginTab("POPUP", "accounts.google.com", () -> {
            });
            LoginJudgment judgment = mock(LoginJudgment.class);
            when(judgment.blocked()).thenReturn(true);
            seen.shown = new JudgeSlot.Result(judgment, mock(LoginScreenDigest.class), Instant.parse("2026-12-08T00:00:00Z"));
            seen.shownTab = STUCK;
            return Optional.of(new Judged(LoginStep.CREDENTIALS, null, LoginForm.Progress.FRESH));
        }).when(steps).press(any(), eq(GOOGLE), any(), anyBoolean(), anyBoolean());

        assertThat(attempt().next()).isFalse();
    }
}
