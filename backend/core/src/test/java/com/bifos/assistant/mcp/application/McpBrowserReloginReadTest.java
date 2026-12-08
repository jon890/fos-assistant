package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.application.port.EarlierLoginCards;
import com.bifos.assistant.mcp.browser.application.BrowserOwnedSites;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.mcp.browser.application.BrowserLoginSignal;
import com.bifos.assistant.mcp.browser.application.LoginScreenGuard;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.dto.BrowserStart;
import com.bifos.assistant.mcp.browser.application.dto.LoginSignal;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 에이전트 브라우저 도구가 로그인 화면을 만나 저장한 로그인으로 다시 로그인했으면 같은 탭을 한 번 더 읽어 화면 글을 돌려주는지 본다
 * (docs/features/browser/in-chat-login/design.md 의 「PR3 같은 실행 안에서 이어 가기」 의 에이전트 도구, 설계 DECISION11). 탭과 신호는 대역이다.
 */
@DisplayName("다시 로그인한 뒤 같은 탭 다시 읽기")
class McpBrowserReloginReadTest {

    private final BrowserAgentControl control = mock(BrowserAgentControl.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserLoginSignal loginSignal = mock(BrowserLoginSignal.class);
    private final BrowserToolAccess access = mock(BrowserToolAccess.class);
    private final McpBrowserTabTools tools = new McpBrowserTabTools(control, tabs, mock(BrowserTabRequests.class), mock(BrowserSiteBlocks.class),
        mock(BrowserToolSites.class), mock(BrowserRunFrames.class), mock(BrowserPageActs.class), access, loginSignal, mock(BrowserPurchaseGrant.class), null, mock(TaskKnowledgeTrail.class), mock(BrowserOwnedSites.class), mock(EarlierLoginCards.class), mock(LoginScreenGuard.class));
    private final CurrentUser user = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);


    @Test
    @DisplayName("다시 로그인 신호를 받으면 같은 탭을 다시 읽고 로그인 카드 대신 새로 읽은 화면 글을 돌려준다")
    void rereadsAfterRelogin() {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(31L);
        McpCaller caller = new McpCaller(user, execution, new McpCallContext("fos-root", "fos-root", "call_1"));
        when(control.status(user)).thenReturn(AgentControlStatus.ALLOWED);
        when(access.start(caller)).thenReturn(BrowserStart.READY);
        PageRead login = new PageRead(PageReadStatus.OK, "www.linkedin.com", "로그인", "로그인 화면",
            false, List.of(Map.of("ref", "e1", "kind", "input", "reason", "secret")), false, "S1");
        PageRead feed = new PageRead(PageReadStatus.OK, "www.linkedin.com", "피드", "로그인한 뒤의 화면", false, List.of(), false, "S2");
        when(tabs.read(7L, "TAB1", caller.browserTabScope())).thenReturn(login, feed);
        when(loginSignal.check(any(), eq("TAB1"), eq(login))).thenReturn(Optional.of(LoginSignal.RELOGGED));
        when(loginSignal.check(any(), eq("TAB1"), eq(feed))).thenReturn(Optional.empty());

        String text = String.valueOf(tools.read(caller, "TAB1"));

        assertThat(text).contains("로그인한 뒤의 화면").doesNotContain("login_required");
        verify(tabs, times(2)).read(7L, "TAB1", caller.browserTabScope());
    }
}
