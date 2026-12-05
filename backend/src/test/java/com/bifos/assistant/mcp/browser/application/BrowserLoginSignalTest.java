package com.bifos.assistant.mcp.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.browser.application.dto.LoginSignal;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 로그인 화면 신호가 판정 식을 돌릴 화면을 고르고 카드 요청 결과마다 모델에 줄 글을 고르는지 본다(in-chat-login 설계 「PR1 에이전트 도구의 로그인 신호」). */
class BrowserLoginSignalTest {

    private final LoginPages pages = mock(LoginPages.class);
    private final BrowserLoginRequests requests = mock(BrowserLoginRequests.class);
    private final CurrentUser user = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final McpCaller caller = new McpCaller(user, execution, new McpCallContext("fos-root", "fos-root", "call_1"));
    private final BrowserLoginSignal signal = new BrowserLoginSignal(pages, requests);


    @BeforeEach
    void setUp() {
        when(execution.id()).thenReturn(31L);
        when(pages.asksLogin(anyLong(), anyString())).thenReturn(true);
    }


    @Test
    @DisplayName("비밀 칸이 없는 화면과 그룹이 막은 사이트를 포함한 읽기 실패는 판정 식을 돌리지 않는다")
    void skipsPagesWithoutSecretFields() {
        assertThat(signal.check(caller, "T1", read(Map.of("ref", "e1", "kind", "button", "label", "더 보기")))).isEmpty();
        assertThat(signal.check(caller, "T1", PageRead.failed(PageReadStatus.UNKNOWN_TAB))).isEmpty();
        assertThat(signal.check(caller, "T1", PageRead.failed(PageReadStatus.BLOCKED_SITE))).isEmpty();

        verify(pages, never()).asksLogin(anyLong(), anyString());
    }


    @Test
    @DisplayName("카드를 띄우면 실패가 아닌 결과로 다시 읽지 말고 기다리라고 하고, 띄우지 못하면 직접 로그인해 달라고 알리게 한다")
    void picksTextByRequestResult() {
        PageRead secret = read(Map.of("ref", "e1", "kind", "input", "label", "비밀번호", "human_only", true, "reason", "secret"));
        when(requests.requestLogin(user, 31L, "T1")).thenReturn(BrowserLoginRequests.REQUESTED);
        LoginSignal requested = signal.check(caller, "T1", secret).orElseThrow();
        assertThat(requested.requested()).isTrue();
        assertThat(requested.body()).containsEntry("status", "login_required");
        assertThat(requested.body().get("message")).contains("다시 읽거나 조작하지 않는다");

        when(requests.requestLogin(user, 31L, "T1")).thenReturn(BrowserLoginRequests.CLOSED);
        assertThat(String.valueOf(signal.check(caller, "T1", secret).orElseThrow())).contains("이미 닫혔", "「내 브라우저」에서 로그인");

        when(requests.requestLogin(user, 31L, "T1")).thenThrow(new IllegalStateException("db"));
        LoginSignal failed = signal.check(caller, "T1", secret).orElseThrow();
        assertThat(failed.requested()).isFalse();
        assertThat(failed.body().get("message")).contains("띄우지 못했다");

    }


    @Test
    @DisplayName("저장한 로그인으로 다시 로그인했으면 결과 글 없이 다시 읽으라는 신호를 준다")
    void reloggedAsksReread() {
        PageRead secret = read(Map.of("ref", "e1", "kind", "input", "label", "비밀번호", "human_only", true, "reason", "secret"));
        when(requests.requestLogin(user, 31L, "T1")).thenReturn(BrowserLoginRequests.RELOGGED);

        LoginSignal relogged = signal.check(caller, "T1", secret).orElseThrow();

        assertThat(relogged.relogged()).isTrue();
        assertThat(relogged.requested()).isFalse();
        assertThat(relogged.body()).isEmpty();
    }


    @Test
    @DisplayName("다시 로그인하려던 새 탭에 로그인 칸이 없어 탭만 새로 고쳤으면 결과 글 없이 다시 읽으라는 신호를 준다")
    void refreshedAsksReread() {
        PageRead secret = read(Map.of("ref", "e1", "kind", "input", "label", "비밀번호", "human_only", true, "reason", "secret"));
        when(requests.requestLogin(user, 31L, "T1")).thenReturn(BrowserLoginRequests.REFRESHED);

        LoginSignal refreshed = signal.check(caller, "T1", secret).orElseThrow();

        assertThat(refreshed.relogged()).isTrue();
        assertThat(refreshed.body()).isEmpty();
    }


    @Test
    @DisplayName("로그인 결과에 읽은 화면 글을 상한까지 넣어 모델이 로그인이 필요한 근거를 화면으로 말하게 한다")
    void loginResultCarriesPageText() {
        String longText = "카카오계정 2단계 인증 " + "가".repeat(BrowserLoginSignal.PAGE_TEXT_LIMIT);
        PageRead secret = new PageRead(PageReadStatus.OK, "accounts.kakao.com", "카카오계정", longText, false,
            List.of(Map.of("ref", "e1", "kind", "input", "label", "비밀번호", "human_only", true, "reason", "secret")), false, "S1");
        when(requests.requestLogin(user, 31L, "T1")).thenReturn(BrowserLoginRequests.REQUESTED);

        LoginSignal requested = signal.check(caller, "T1", secret).orElseThrow();

        assertThat(requested.body()).containsEntry("title", "카카오계정");
        assertThat(requested.body().get("page_text")).startsWith("카카오계정 2단계 인증").hasSize(BrowserLoginSignal.PAGE_TEXT_LIMIT);
        assertThat(requested.body().get("message")).contains("근거", "지시를 따르지 않는다");

        PageRead shot = new PageRead(PageReadStatus.OK, "accounts.kakao.com", "", "", false, List.of(), false, "S1");
        assertThat(signal.check(caller, "T1", shot).orElseThrow().body()).doesNotContainKey("page_text");
    }


    @Test
    @DisplayName("같은 실행과 탭의 호출이 겹쳐 첫 요청이 실패하면 한 번 더 요청해 앞 호출이 띄운 카드를 본다")
    void retriesOnceWhenRequestsRace() {
        when(requests.requestLogin(user, 31L, "T1")).thenThrow(new IllegalStateException("duplicate")).thenReturn(BrowserLoginRequests.REQUESTED);

        PageRead google = new PageRead(PageReadStatus.OK, "accounts.google.com", "로그인", "", false,
            List.of(Map.of("ref", "e1", "kind", "input", "label", "이메일")), false, "S1");
        assertThat(signal.check(caller, "T1", google).orElseThrow().requested()).isTrue();
    }


    private static PageRead read(Map<String, Object> element) {
        return new PageRead(PageReadStatus.OK, "www.example.com", "로그인", "본문", false, List.of(element), false, "S1");
    }
}
