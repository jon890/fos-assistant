package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.browser.login.application.dto.ProviderFill;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 사람이 카드에서 다시 요청해 돌아온 로그인 화면에 저장값을 넣을 때 시도 상한에 세지 않고 기록은 남기며, 저장한 로그인 호스트의 로그인 화면에만 넣는지 본다
 * (docs/features/browser/in-chat-login/design.md 의 「PR6 다시 요청」, 스펙 DECISION58).
 */
@DisplayName("저장값 넣기")
class SavedLoginFillTest {

    private static final Long OWNER = 7L;
    private static final String LOGIN = "https://nid.naver.com/nidlogin.login";

    private final SavedLogins saved = mock(SavedLogins.class);
    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final BrowserSiteBlocks sites = mock(BrowserSiteBlocks.class);
    private final SavedLoginWorkLogs workLogs = mock(SavedLoginWorkLogs.class);
    private final SavedLoginFill fill = new SavedLoginFill(saved, driver, sites, workLogs);
    private final LoginTab tab = new LoginTab("LOGIN1", "nid.naver.com", () -> {
    });
    private final LoginForm form = new LoginForm(LOGIN, 1, false,
        List.of(new LoginForm.Field(0, "username", true, false), new LoginForm.Field(1, "password", true, false)));


    @BeforeEach
    void setUp() {
        when(driver.resumeWork(OWNER, tab)).thenReturn(true);
        when(saved.available()).thenReturn(true);
        when(workLogs.opening(any(), any(), anyString())).thenReturn(1L);
        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 3, null)));
        when(saved.open(eq(OWNER), eq("naver.com"), anySet())).thenAnswer(ignored -> Optional.of(new LoginCredentials(
            "fos-test-user".getBytes(StandardCharsets.UTF_8), "fos-test-secret-Vb8".getBytes(StandardCharsets.UTF_8))));
        when(sites.loginForUser(anyLong())).thenReturn(url -> false);
        when(driver.progress(eq(OWNER), eq("nid.naver.com"), any(), anyDouble(), anySet())).thenReturn(LoginForm.Progress.FRESH);
        when(driver.judge(eq(OWNER), eq(tab), any())).thenReturn(new Judged(LoginStep.CREDENTIALS, form, LoginForm.Progress.FRESH));
    }


    @Test
    @DisplayName("시도 상한에 이른 줄이라도 사람이 다시 요청한 로그인 화면에는 넣고, 상한에 세지 않으며 USED 를 기록한다")
    void cardFillDoesNotCountAttempts() {
        LoginForm.Progress after = new LoginForm.Progress("nid.naver.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"),
            false);
        when(driver.fill(eq(OWNER), eq(tab), any(), any())).thenReturn(new Judged(LoginStep.DONE, null, after, true));

        Optional<Judged> result = fill.card(OWNER, tab, "naver.com", form, LoginStep.CREDENTIALS);

        assertThat(result).map(Judged::step).contains(LoginStep.DONE);
        verify(saved, never()).markAttempt(anyLong(), anyString());
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.USED, null);
    }


    @Test
    @DisplayName("카드의 꺼내기는 실행 없는 작업 기록을, 간편 다시 로그인의 계정 로그인은 부른 실행의 작업 기록을 남긴다")
    void workLogContextFollowsCaller() {
        LoginForm.Progress after = new LoginForm.Progress("nid.naver.com", Optional.of(LoginStep.CREDENTIALS), 1, Set.of("username", "password"),
            false);
        when(driver.fill(eq(OWNER), eq(tab), any(), any())).thenReturn(new Judged(LoginStep.DONE, null, after, true));

        fill.card(OWNER, tab, "naver.com", form, LoginStep.CREDENTIALS);
        ProviderFill provider = fill.provider(OWNER, tab, "naver.com", form, LoginStep.CREDENTIALS, false, 11L).orElseThrow();

        verify(workLogs).opening(OWNER, null, "naver.com");
        verify(workLogs).opening(OWNER, 11L, "naver.com");
        verify(workLogs, times(1)).finished(any(), any());

        // 간편 로그인은 팝업이 닫힌 뒤의 판정으로 결과를 채운다
        fill.finishProvider(provider, new Judged(LoginStep.DONE, null, after));
        verify(workLogs, times(2)).finished(1L, WorkLogResult.DONE);
    }


    @Test
    @DisplayName("저장한 로그인 호스트 밖이나 막는 사이트의 화면에는 넣지 않고 BLOCKED 를 기록하며, 쓸 수 있는 저장값이 없으면 기록 없이 넣지 않는다")
    void refusesOtherHostsAndMissingValues() {
        LoginForm other = new LoginForm("https://evil.naver.com/login", 1, false, form.fields());
        assertThat(fill.card(OWNER, tab, "naver.com", other, LoginStep.CREDENTIALS)).isEmpty();
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE);

        when(sites.loginForUser(anyLong())).thenReturn(url -> true);
        assertThat(fill.card(OWNER, tab, "naver.com", form, LoginStep.CREDENTIALS)).isEmpty();
        verify(saved).record(OWNER, "naver.com", SavedLoginEvent.BLOCKED, SavedLoginReason.SITE_BLOCKED);

        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.empty());
        assertThat(fill.card(OWNER, tab, "naver.com", form, LoginStep.CREDENTIALS)).isEmpty();

        verify(driver, never()).fill(anyLong(), any(), any(), any());
        verify(saved, never()).open(anyLong(), anyString(), anySet());
    }


    @Test
    @DisplayName("간편 로그인 방식만 있는 줄은 넣을 값이 없어 다시 요청에도 계정 로그인에도 넣지 않고 기록과 시도를 남기지 않는다")
    void methodOnlyRowIsNotFilled() {
        when(saved.target(OWNER, "naver.com")).thenReturn(Optional.of(new SavedLoginTarget("nid.naver.com", 0,
            LoginMethod.provider("카카오로 로그인", "카카오", List.of()))));

        assertThat(fill.card(OWNER, tab, "naver.com", form, LoginStep.CREDENTIALS)).isEmpty();
        assertThat(fill.provider(OWNER, tab, "naver.com", form, LoginStep.CREDENTIALS, true, null)).isEmpty();

        verify(saved, never()).open(anyLong(), anyString(), anySet());
        verify(saved, never()).markAttempt(anyLong(), anyString());
        verify(saved, never()).record(anyLong(), anyString(), any(), any());
    }
}
