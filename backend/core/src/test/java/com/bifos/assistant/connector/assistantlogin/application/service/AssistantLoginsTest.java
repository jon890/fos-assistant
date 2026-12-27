package com.bifos.assistant.connector.assistantlogin.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.dto.SavedLoginHint;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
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

    private final LoginWorks works = mock(LoginWorks.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final AgentExecution origin = mock(AgentExecution.class);
    private final AssistantLogins logins = new AssistantLogins(works, saved);


    @BeforeEach
    void work() {
        when(origin.id()).thenReturn(ORIGIN);
        when(origin.userId()).thenReturn(OWNER);
        when(works.of(origin)).thenReturn(Optional.of(WORK));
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
    @DisplayName("저장한 로그인을 읽지 못하면 던지지 않고 카드가 뜨게 한다")
    void failureLeadsToCard() {
        when(saved.hint(OWNER, SITE, WORK)).thenThrow(new IllegalStateException("db down"));

        assertThat(logins.untried(origin, SITE)).isFalse();
    }


    private void saved(SavedLoginStatus status, int left, String method) {
        when(saved.hint(OWNER, SITE, WORK)).thenReturn(Optional.of(new SavedLoginHint(status, left, false, method)));
    }
}
