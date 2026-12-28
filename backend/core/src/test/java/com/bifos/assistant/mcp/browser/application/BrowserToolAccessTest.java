package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices.Reason;
import com.bifos.assistant.mcp.browser.application.dto.BrowserHolder;
import com.bifos.assistant.mcp.browser.application.dto.BrowserHolder.Kind;
import com.bifos.assistant.mcp.browser.application.dto.BrowserHolder.State;
import com.bifos.assistant.proactive.check.application.BrowserStartPolicy;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 브라우저를 쓰지 못할 때 비서 도구가 받는 거절 결과다(docs/features/browser/handoff-screen/design.md 의 「"외부 서비스 연결" 화면의 브라우저 칸(2번)」). */
class BrowserToolAccessTest {
    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final BrowserRefusalNotices notices = mock(BrowserRefusalNotices.class);
    private final BrowserTurnRequests turns = mock(BrowserTurnRequests.class);
    private final BrowserToolAccess access = new BrowserToolAccess(
        mock(BrowserStartPolicy.class), mock(UserBrowserRevival.class), notices, turns, TestBrowserScopes.none(), RESOURCES);


    private McpCaller caller() {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        when(origin.conversationId()).thenReturn(40L);
        return new McpCaller(OWNER, origin, new McpCallContext("root", "root", "call_1"));
    }


    @Test
    @DisplayName("사용자가 꺼 둔 거절은 링크로 외부 서비스 연결 화면의 브라우저 칸을 주고 대화에 알림 줄을 한 번 남긴다")
    void userOffLinksToBrowserSection() {
        Map<String, Object> body = access.refusal(caller(), AgentControlStatus.USER_OFF);

        assertThat(body).containsEntry("status", "user_off").containsEntry("link", "/connections#browser");
        verify(notices).post(31L, 40L, Reason.USER_OFF);
    }


    @Test
    @DisplayName("관리자가 꺼 둔 거절은 사용자가 고칠 곳이 없어 링크를 주지 않는다")
    void adminOffHasNoLink() {
        Map<String, Object> body = access.refusal(caller(), AgentControlStatus.ADMIN_OFF);

        assertThat(body).containsEntry("status", "admin_off").doesNotContainKey("link");
        verify(notices).post(31L, 40L, Reason.ADMIN_OFF);
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource({"GRANTED, given_back, 이미 마쳤다", "HANDED, human_held, 넘긴 카드", "HUMAN, human_held, 쓰는 중",
        "OTHER, not_your_turn, 다른 일이"})
    @DisplayName("도는 도중 사람이 쥐어 끝난 도구는 까닭마다 상태가 다르고, 어느 까닭이든 같은 호출을 다시 하지 않고 화면을 먼저 읽게 한다")
    void interruptedToolReadsScreenFirst(BrowserTurnReason reason, String status, String message) {
        McpCaller caller = caller();
        when(turns.interrupted(caller.originExecution())).thenReturn(reason == BrowserTurnReason.GRANTED ? BrowserTurnAnswer.GRANTED : BrowserTurnAnswer.refused(reason, 0));

        Map<String, Object> result = access.humanHeld(caller, "눌렀는지 모른다");

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(result.toString()).contains("\"status\":\"" + status + "\"", message, "눌렀는지 모른다", "browser_page_read", "되풀이하지 않는다")
            .doesNotContain("같은 호출을 다시");
    }


    @Test
    @DisplayName("차례가 아니라는 거절과 도중에 끊긴 답은 지금 브라우저를 쓰는 일의 이름, 상태, 링크를 함께 싣는다")
    void refusalCarriesHolder() {
        McpCaller caller = caller();
        when(turns.request(caller.originExecution())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, 1));
        when(turns.interrupted(caller.originExecution())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0));
        when(turns.holder(caller.originExecution()))
            .thenReturn(Optional.of(new BrowserHolder(Kind.CARD, "쇼핑몰 로그인", State.AWAITING_USER, "/chat/c1", null)));

        assertThat(access.turn(caller).orElseThrow().toString()).contains("\"status\":\"not_your_turn\"", "\"kind\":\"card\"", "\"name\":\"쇼핑몰 로그인\"",
            "\"state\":\"awaiting_user\"", "\"link\":\"/chat/c1\"", "끝내거나 그만두면 풀린다").doesNotContain("more_cards");
        assertThat(access.humanHeld(caller, "읽지 않았다").toString()).contains("\"status\":\"human_held\"", "\"link\":\"/chat/c1\"");
    }


    @Test
    @DisplayName("사람이 쓰는지 다시 보지 못해도 도구가 터지지 않고 사람이 쓰는 중이라고 답한다")
    void interruptedCheckFailureStillAnswers() {
        McpCaller caller = caller();
        when(turns.interrupted(caller.originExecution())).thenThrow(new IllegalStateException("db"));

        assertThat(access.humanHeld(caller, "읽지 않았다").toString()).contains("human_held", "읽지 않았다");
    }
}
