package com.bifos.assistant.connector.assistantlogin.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.dto.SavedLoginHint;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AssistantLoginsTest {

    private static final Long OWNER = 1L;
    private static final Long ORIGIN = 5L;
    private static final String SITE = "example.com";
    private static final String WORK = "turn:5";
    private static final int ALL = SavedLoginHistory.WORK_ATTEMPTS;
    private static final BrowserKey KEY = new BrowserKey(OWNER, WORK);

    private final LoginWorks works = mock(LoginWorks.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final AgentExecution origin = mock(AgentExecution.class);
    private final AssistantLogins logins = new AssistantLogins(works, saved, tabs, executions);


    @BeforeEach
    void openLoginPage() {
        when(origin.id()).thenReturn(ORIGIN);
        when(origin.userId()).thenReturn(OWNER);
        when(executions.findById(ORIGIN)).thenReturn(Optional.of(origin));
        when(works.of(origin)).thenReturn(Optional.of(WORK));
        when(tabs.current(KEY)).thenReturn(Optional.of(new CdpTarget("TAB1", "로그인", "https://login.example.com/")));
    }


    @Test
    @DisplayName("써 보지 않은 저장한 로그인은 한 일에 한 번만 알리고, 그 뒤에는 카드가 뜨게 한다")
    void tellsUntriedLoginOnce() {
        saved(SavedLoginStatus.READY, ALL, null);

        assertThat(logins.untried(origin, SITE)).isTrue();
        assertThat(logins.untried(origin, SITE)).isFalse();
    }


    @Test
    @DisplayName("저장한 로그인이 없거나, 틀린 값으로 표시됐거나, 이 일이 이미 넣어 봤거나, 어느 일인지 모르면 알리지 않는다")
    void tellsNothingWhenNotUsable() {
        when(saved.hint(OWNER, SITE, WORK)).thenReturn(Optional.empty());
        assertThat(logins.untried(origin, SITE)).as("저장한 로그인 없음").isFalse();
        saved(SavedLoginStatus.RECHECK, ALL, null);
        assertThat(logins.untried(origin, SITE)).as("틀린 값").isFalse();
        saved(SavedLoginStatus.READY, ALL - 1, null);
        assertThat(logins.untried(origin, SITE)).as("이미 넣어 봄").isFalse();
        saved(SavedLoginStatus.READY, ALL, null);
        when(works.of(origin)).thenReturn(Optional.empty());
        assertThat(logins.untried(origin, SITE)).as("일의 번호를 모름").isFalse();
    }


    @Test
    @DisplayName("비밀번호 없이 간편 로그인만 기억한 사이트도 비서에게 알린다")
    void tellsRememberedProvider() {
        saved(null, 0, "카카오로 로그인");

        assertThat(logins.untried(origin, SITE)).isTrue();
    }


    @Test
    @DisplayName("플러그인이 로그인에서 멈추면 비서가 보는 화면이 그 탭일 때만 비서에게 넘긴다")
    void handsStoppedTabOnlyWhenCurrent() {
        saved(SavedLoginStatus.READY, ALL, null);

        assertThat(logins.stopped(KEY, ORIGIN, "TAB2")).as("다른 탭").isFalse();
        assertThat(logins.stopped(KEY, ORIGIN, "TAB1")).isTrue();
    }


    @Test
    @DisplayName("비서에게 넘긴 뒤 값을 넣고 다시 멈추면 남은 횟수 안에서 또 넘기고, 넣지 않고 멈추거나 횟수를 다 쓰면 카드가 뜨게 한다")
    void handsAgainOnlyAfterTrying() {
        saved(SavedLoginStatus.READY, ALL, null);
        assertThat(logins.stopped(KEY, ORIGIN, "TAB1")).isTrue();
        assertThat(logins.stopped(KEY, ORIGIN, "TAB1")).as("넣어 보지 않고 다시 멈춤").isFalse();

        saved(SavedLoginStatus.READY, ALL - 1, null);
        assertThat(logins.stopped(KEY, ORIGIN, "TAB1")).as("한 번 넣어 봄").isTrue();
        saved(SavedLoginStatus.READY, 0, null);
        assertThat(logins.stopped(KEY, ORIGIN, "TAB1")).as("횟수를 다 씀").isFalse();
    }


    @Test
    @DisplayName("브라우저를 읽지 못하면 던지지 않고 카드가 뜨게 한다")
    void failureLeadsToCard() {
        when(tabs.current(KEY)).thenThrow(new IllegalStateException("browser down"));

        assertThat(logins.stopped(KEY, ORIGIN, "TAB1")).isFalse();
    }


    private void saved(SavedLoginStatus status, int left, String method) {
        when(saved.hint(OWNER, SITE, WORK)).thenReturn(Optional.of(new SavedLoginHint(status, left, false, method)));
    }
}
