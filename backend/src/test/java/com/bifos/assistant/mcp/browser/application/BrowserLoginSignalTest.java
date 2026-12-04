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
    @DisplayName("같은 실행과 탭의 호출이 겹쳐 첫 요청이 실패하면 한 번 더 요청해 앞 호출이 띄운 카드를 본다")
    void retriesOnceWhenRequestsRace() {
        when(requests.requestLogin(user, 31L, "T1")).thenThrow(new IllegalStateException("duplicate")).thenReturn(BrowserLoginRequests.REQUESTED);

        PageRead google = new PageRead(PageReadStatus.OK, "accounts.google.com", "로그인", "", false,
            List.of(Map.of("ref", "e1", "kind", "input", "label", "이메일")), false, "S1");
        assertThat(signal.check(caller, "T1", google).orElseThrow().requested()).isTrue();
    }


    @Test
    @DisplayName("방금 연 탭이 로그인 화면이면 읽기 없이 카드를 띄우고 결과에 탭 번호를 더하며, 아니면 카드를 요청하지 않는다")
    void openedTabRaisesCard() {
        when(pages.opensLogin(7L, "K1")).thenReturn(true);
        when(requests.requestLogin(user, 31L, "K1")).thenReturn(BrowserLoginRequests.REQUESTED);

        LoginSignal opened = signal.opened(caller, "K1").orElseThrow();

        assertThat(opened.requested()).isTrue();
        assertThat(opened.body()).containsEntry("status", "login_required").containsEntry("tab_id", "K1");

        when(requests.requestLogin(user, 31L, "K1")).thenReturn(BrowserLoginRequests.RELOGGED);
        assertThat(signal.opened(caller, "K1").orElseThrow().relogged()).isTrue();

        assertThat(signal.opened(caller, "K2")).isEmpty();
        verify(requests, never()).requestLogin(user, 31L, "K2");
    }


    private static PageRead read(Map<String, Object> element) {
        return new PageRead(PageReadStatus.OK, "www.example.com", "로그인", "본문", false, List.of(element), false, "S1");
    }
}
