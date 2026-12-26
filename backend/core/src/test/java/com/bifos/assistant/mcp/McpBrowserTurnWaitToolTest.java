package com.bifos.assistant.mcp;

import com.bifos.assistant.browser.lock.application.dto.HeldLogin;
import com.bifos.assistant.browser.lock.application.dto.LoginCardWish;
import com.bifos.assistant.browser.lock.application.port.HeldLoginCards;
import com.bifos.assistant.mcp.browser.application.TestBrowserScopes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.mcp.browser.application.McpBrowserTurnWaitTool;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 하위 작업이 아닌 실행이 브라우저 차례를 기다리는 도구다(docs/features/agent/multi-task-card/design.md 의 「브라우저 차례(PR3)」). */
class McpBrowserTurnWaitToolTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final BrowserTurnRequests turns = mock(BrowserTurnRequests.class);
    private final BrowserToolSites toolSites = mock(BrowserToolSites.class);
    private final HeldLoginCards logins = mock(HeldLoginCards.class);
    private final McpBrowserTurnWaitTool tool = new McpBrowserTurnWaitTool(turns, toolSites, TestBrowserScopes.none(), logins);


    @Test
    @DisplayName("차례가 오면 granted 로 답하고 도구 줄에 건수를 적지 않는다")
    void grantedAnswer() {
        McpCaller caller = caller(null);
        when(turns.await(caller.originExecution())).thenReturn(BrowserTurnAnswer.GRANTED);

        Map<String, Object> result = tool.await(caller, LoginCardWish.ASK);

        assertThat(text(result)).contains("\"status\":\"granted\"");
        verify(toolSites, never()).record(any(), any(), any());
    }


    @Test
    @DisplayName("상한까지 차례가 오지 않으면 앞에 선 수와 함께 다시 부르라고 답하고 도구 줄에 기다림 글과 다른 작업 종류를 적는다")
    void waitingAnswer() {
        McpCaller caller = caller(null);
        when(turns.await(caller.originExecution())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 2));

        Map<String, Object> result = tool.await(caller, LoginCardWish.ASK);

        assertThat(text(result)).contains("\"status\":\"waiting\"", "\"ahead\":2", "다시 부른다");
        verify(toolSites).record(31L, "call_1", "다른 작업이 브라우저를 쓰는 중이에요 · 앞에 2건", BrowserToolSites.OTHER);
    }


    @Test
    @DisplayName("너무 오래 기다려 포기하면 gave_up 실패로 답하고 브라우저를 다시 부르지 말라고 안내한다")
    void gaveUpAnswer() {
        McpCaller caller = caller(null);
        when(turns.await(caller.originExecution())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.GAVE_UP, 0));

        Map<String, Object> result = tool.await(caller, LoginCardWish.ASK);

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(text(result)).contains("\"status\":\"gave_up\"", "다시 말씀해 주시면");
        verify(toolSites).record(31L, "call_1", "브라우저를 오래 쓸 수 없어 멈췄어요", BrowserToolSites.GAVE_UP);
    }


    @Test
    @DisplayName("사람이 쥔 동안이면 다시 부르라고 답하고 도구 줄에 돌려주기를 부탁하는 글과 사람 종류를 적는다")
    void humanAnswer() {
        McpCaller caller = caller(null);
        when(turns.await(caller.originExecution())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0));

        Map<String, Object> result = tool.await(caller, LoginCardWish.ASK);

        assertThat(text(result)).contains("\"status\":\"waiting\"");
        verify(toolSites).record(31L, "call_1", "브라우저를 돌려주시면 이어 할게요", BrowserToolSites.HUMAN);
    }


    @Test
    @DisplayName("서버가 로그인을 확인하는 중이면 다시 부르게 하고, 로그인이 끝나 차례가 오면 멈춘 일을 이어 가게 한다")
    void checkingAnswer() {
        McpCaller caller = caller(null);
        when(logins.find(7L, 31L, LoginCardWish.ASK)).thenReturn(Optional.of(new HeldLogin(HeldLogin.State.CHECKING, "example.org", 3, false)));
        when(turns.await(caller.originExecution())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HELD, 0), BrowserTurnAnswer.GRANTED);

        assertThat(text(tool.await(caller, LoginCardWish.ASK))).contains("\"status\":\"waiting\"", "다시 부른다");
        assertThat(text(tool.await(caller, LoginCardWish.ASK))).contains("\"status\":\"granted\"", "멈춘 일을 이어");
    }


    @Test
    @DisplayName("사람이 원격 화면에서 로그인하는 중이면 되풀이하지 말고 확인하는 중이라고 알리게 한다")
    void handsOnAnswer() {
        McpCaller caller = caller(null);
        when(logins.find(7L, 31L, LoginCardWish.REPLACE)).thenReturn(Optional.of(new HeldLogin(HeldLogin.State.HANDS_ON, "example.org", 3, false)));
        when(turns.await(caller.originExecution())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HELD, 0));

        assertThat(text(tool.await(caller, LoginCardWish.REPLACE))).contains("\"status\":\"login_checking\"", "되풀이해 부르지 않는다");
    }


    @Test
    @DisplayName("로그인을 기다리는 글이면 차례를 기다리지 않고, 로그인이 끝나면 저절로 이어 간다고 알리게 한다")
    void keptAnswer() {
        McpCaller caller = caller(null);
        when(logins.find(7L, 31L, LoginCardWish.KEEP)).thenReturn(Optional.of(new HeldLogin(HeldLogin.State.KEPT, "example.org", 3, false)));

        assertThat(text(tool.await(caller, LoginCardWish.KEEP))).contains("\"status\":\"login_kept\"", "저절로 이어 간다", "다시 부르거나");
        verify(turns, never()).await(any());
    }


    @Test
    @DisplayName("카드에 바라는 것은 정해 둔 두 값만 받고, 없으면 읽기만 한다")
    void readsWish() {
        JsonMapper json = JsonMapper.builder().build();
        assertThat(McpBrowserTurnWaitTool.wish(null)).contains(LoginCardWish.ASK);
        assertThat(McpBrowserTurnWaitTool.wish(json.valueToTree("replace"))).contains(LoginCardWish.REPLACE);
        assertThat(McpBrowserTurnWaitTool.wish(json.valueToTree("keep"))).contains(LoginCardWish.KEEP);
        assertThat(McpBrowserTurnWaitTool.wish(json.valueToTree("close"))).isEmpty();
        assertThat(McpBrowserTurnWaitTool.wish(json.valueToTree(true))).isEmpty();
    }


    @Test
    @DisplayName("맡긴 하위 작업은 기다리지 않고 멈추라는 실패로 답한다")
    void subtaskDoesNotWait() {
        McpCaller caller = caller(5L);

        Map<String, Object> result = tool.await(caller, LoginCardWish.ASK);

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(text(result)).contains("subtask");
        verify(turns, never()).await(any());
    }


    private static McpCaller caller(Long subtaskId) {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        when(origin.treeRootId()).thenReturn(30L);
        when(origin.subtaskId()).thenReturn(subtaskId);
        return new McpCaller(OWNER, origin, new McpCallContext("root", "root", "call_1"));
    }


    @SuppressWarnings("unchecked")
    private static String text(Map<String, Object> result) {
        return ((List<Map<String, Object>>)result.get("content")).get(0).get("text").toString();
    }
}
