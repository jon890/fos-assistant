package com.bifos.assistant.mcp.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.ShownCode;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** 화면을 넘기기 전에 앱에 넣을 코드가 있으면 로그인 카드로 바꾸는지 본다. */
class HandoffShownCodesTest {
    private final BrowserShownCodes shownCodes = mock(BrowserShownCodes.class);
    private final McpBrowserLoginNeededTool logins = mock(McpBrowserLoginNeededTool.class);
    private final HandoffShownCodes codes = new HandoffShownCodes(shownCodes, logins);
    private final McpCaller caller = mock(McpCaller.class);


    @Test
    @DisplayName("코드가 없는 화면은 로그인 알림을 부르지 않고 그대로 넘긴다")
    void handsOffWithoutCode() {
        when(shownCodes.read(caller, "T1")).thenReturn(Optional.empty());

        assertThat(codes.before(caller, "T1", null, false)).isEqualTo(new ShownCode(Optional.empty(), Optional.empty()));
        verify(logins, never()).notify(any(), any(), any());
    }


    @Test
    @DisplayName("코드가 뜬 화면은 넘기는 대신 로그인 카드를 띄운 결과를 준다")
    void codeOpensLoginCard() {
        Map<String, Object> login = McpToolService.success("{\"status\":\"login_required\",\"code\":\"1234567\"}");
        when(shownCodes.read(caller, "T1")).thenReturn(Optional.of("1234567"));
        when(logins.notify(caller, "앱에 넣어 주세요", null)).thenReturn(login);

        assertThat(codes.before(caller, "T1", "앱에 넣어 주세요", false).login()).containsSame(login);
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"login_required", "site_change_pending"})
    @DisplayName("로그인 알림의 답에 코드가 없으면 먼저 읽은 코드와 알리는 글을 더하고 나머지 칸은 그대로 둔다")
    void addsMissingCode(String status) {
        when(shownCodes.read(caller, "T1")).thenReturn(Optional.of("1234567"));
        when(logins.notify(caller, null, null))
            .thenReturn(McpToolService.success("{\"status\":\"" + status + "\",\"cardId\":\"c1\",\"message\":\"카드에서 고른다.\"}"));

        JsonNode body = McpBrowserLoginNeededTool.body(codes.before(caller, "T1", null, false).login().orElseThrow());

        assertThat(body.path("status").asString()).isEqualTo(status);
        assertThat(body.path("cardId").asString()).isEqualTo("c1");
        assertThat(body.path("code").asString()).isEqualTo("1234567");
        assertThat(body.path("message").asString()).startsWith(BrowserShownCodes.TELL).endsWith("카드에서 고른다.");
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"relogged", "refreshed"})
    @DisplayName("저장한 로그인으로 들어갔거나 화면을 새로 고쳤으면 쓸모없어진 코드를 답에 더하지 않는다")
    void dropsCodeAfterRelogin(String status) {
        Map<String, Object> login = McpToolService.success("{\"status\":\"" + status + "\"}");
        when(shownCodes.read(caller, "T1")).thenReturn(Optional.of("1234567"));
        when(logins.notify(caller, null, null)).thenReturn(login);

        assertThat(codes.before(caller, "T1", null, false).login()).containsSame(login);
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"not_login", "not_login_screen"})
    @DisplayName("로그인 화면이 아니라고 하면 화면을 넘기되 코드를 잃지 않는다")
    void keepsCodeWhenNotLogin(String status) {
        when(shownCodes.read(caller, "T1")).thenReturn(Optional.of("1234567"));
        when(logins.notify(caller, null, null)).thenReturn(McpToolService.success("{\"status\":\"" + status + "\"}"));

        assertThat(codes.before(caller, "T1", null, false)).isEqualTo(new ShownCode(Optional.of("1234567"), Optional.empty()));
    }


    @Test
    @DisplayName("로그인 카드를 띄우지 못했으면 코드와 함께 화면을 넘기고, 사람이 가져가 멈췄으면 그 답을 그대로 준다")
    void failureFallsBackToHandoff() {
        when(shownCodes.read(caller, "T1")).thenReturn(Optional.of("1234567"));
        when(logins.notify(caller, null, null)).thenReturn(failure("unavailable"));
        assertThat(codes.before(caller, "T1", null, false)).isEqualTo(new ShownCode(Optional.of("1234567"), Optional.empty()));

        Map<String, Object> held = failure(BrowserToolAccess.HUMAN_HELD);
        when(logins.notify(caller, null, null)).thenReturn(held);
        assertThat(codes.before(caller, "T1", null, false).login()).containsSame(held);
    }


    @Test
    @DisplayName("사용자가 화면을 넘겨 달라고 했으면 로그인 카드로 바꾸지 않고 코드만 읽는다")
    void userAskedKeepsHandoff() {
        when(shownCodes.read(caller, "T1")).thenReturn(Optional.of("1234567"));

        assertThat(codes.before(caller, "T1", null, true)).isEqualTo(new ShownCode(Optional.of("1234567"), Optional.empty()));
        verify(logins, never()).notify(any(), any(), any());
    }


    @Test
    @DisplayName("코드를 읽는 사이 사람이 화면을 가져갔으면 코드 없이 넘긴다")
    void heldWhileReading() {
        when(shownCodes.read(caller, "T1")).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "사람이 쥔 화면"));

        assertThat(codes.before(caller, "T1", null, false)).isEqualTo(new ShownCode(Optional.empty(), Optional.empty()));
    }


    private static Map<String, Object> failure(String status) {
        return McpToolService.jsonFailure(Map.of("status", status), ToolFailureText.askUser(status));
    }
}
