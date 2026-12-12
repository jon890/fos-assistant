package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.browser.application.dto.SimpleAuthCall;
import com.bifos.assistant.mcp.browser.application.dto.SimpleAuthEntryVerdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.SimpleAuthRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * 간편인증 카드 요청 도구의 인자 읽기와 꺼 둔 동안의 거절을 본다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」).
 */
@DisplayName("간편인증 카드 요청 도구")
class McpBrowserSimpleAuthRequestToolTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    private static Optional<SimpleAuthCall> call(String json) {
        return McpBrowserSimpleAuthRequestTool.callOf(JSON.readTree(json));
    }


    @Test
    @DisplayName("앱, 칸과 종류, 요청 단추, 여는 단추의 요소 번호를 읽는다")
    void readsArguments() {
        SimpleAuthCall call = call("""
            {"apps": ["e3", "e4"], "fields": [{"ref": "e7", "kind": "name"}, {"ref": "e8", "kind": "rrn_back"}], "submit": "e12", "entry": "e2",
             "message": "카드에서 본인 정보를 넣어 주세요"}
            """).orElseThrow();

        assertThat(call.request().apps()).containsExactly("e3", "e4");
        assertThat(call.request().fields()).containsExactly(new SimpleAuthRequest.Field("e7", "name"), new SimpleAuthRequest.Field("e8", "rrn_back"));
        assertThat(call.request().submit()).isEqualTo("e12");
        assertThat(call.request().entry()).isEqualTo("e2");
        assertThat(call.message()).isEqualTo("카드에서 본인 정보를 넣어 주세요");
    }


    @Test
    @DisplayName("본인 정보 칸이 아직 없는 화면에서 앱과 칸, 요청 단추 없이 여는 항목(entry)만 적은 부름을 읽고, 여는 항목도 없거나 일부만 적은 부름은 거절한다")
    void readsEntryOnlyCall() {
        SimpleAuthCall call = call("{\"entry\": \"e5\", \"message\": \"간편인증을 골라 주세요\"}").orElseThrow();

        assertThat(call.request().apps()).isEmpty();
        assertThat(call.request().fields()).isEmpty();
        assertThat(call.request().submit()).isNull();
        assertThat(call.request().entry()).isEqualTo("e5");
        assertThat(call.message()).isEqualTo("간편인증을 골라 주세요");
        assertThat(call("{}")).isEmpty();
        assertThat(call("{\"entry\": \"#tab\"}")).isEmpty();
        assertThat(call("{\"entry\": \"e5\", \"submit\": \"e2\"}")).isEmpty();
    }


    @Test
    @DisplayName("여는 항목 확인이 지나면 확인한 신원으로 누르게 하고, 칸이 나왔으면 카드를 띄웠다고 하지 않고 화면을 다시 읽어 이 도구를 다시 부르라고 답한다")
    void answersEntryOpened() {
        SimpleAuthRequests requests = mock(SimpleAuthRequests.class);
        BrowserAgentControl control = mock(BrowserAgentControl.class);
        BrowserToolAccess access = mock(BrowserToolAccess.class);
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        McpCaller caller = mock(McpCaller.class);
        AgentExecution origin = mock(AgentExecution.class);
        CurrentUser user = new CurrentUser(7L, "u@example.com", "u", 1L, UserRole.MEMBER);
        when(caller.user()).thenReturn(user);
        when(caller.originExecution()).thenReturn(origin);
        when(origin.id()).thenReturn(99L);
        when(origin.conversationId()).thenReturn(10L);
        when(control.status(user)).thenReturn(AgentControlStatus.ALLOWED);
        when(access.turn(caller)).thenReturn(Optional.empty());
        when(tabs.current(7L)).thenReturn(Optional.of(new CdpTarget("T1", "", "https://login.example.com/")));
        SimpleAuthRequest entryOnly = new SimpleAuthRequest(List.of(), List.of(), null, "e5");
        List<Object> identity = List.of("doc", List.of("e5", "link", "간편인증", true));
        when(requests.openEntry(user, 99L, "T1", "e5", identity, null)).thenReturn(SimpleAuthRequests.ENTRY_OPENED);
        SimpleAuthEntryCheck entryCheck = mock(SimpleAuthEntryCheck.class);
        when(entryCheck.check(caller, "T1", "e5")).thenReturn(new SimpleAuthEntryVerdict(null, identity));
        McpBrowserSimpleAuthRequestTool tool = new McpBrowserSimpleAuthRequestTool(control, access, tabs, requests, new SavedLoginProperties(true, true),
            entryCheck);

        Map<String, Object> result = tool.request(caller, new SimpleAuthCall(entryOnly, null));

        assertThat(result.get("isError")).isEqualTo(false);
        assertThat(String.valueOf(result.get("content"))).contains(SimpleAuthRequests.ENTRY_OPENED, "카드는 아직 띄우지 않았다", "browser_page_read",
            "다시 부른다");
    }


    @Test
    @DisplayName("여는 항목 확인이 거절하면(결제 단추, 로그인 화면이 아님, 승인 주소 링크) 서버에 누르기를 청하지 않고 그 거절을 돌려준다")
    void refusesEntryWhenCheckRefuses() {
        SimpleAuthRequests requests = mock(SimpleAuthRequests.class);
        BrowserAgentControl control = mock(BrowserAgentControl.class);
        BrowserToolAccess access = mock(BrowserToolAccess.class);
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        McpCaller caller = mock(McpCaller.class);
        AgentExecution origin = mock(AgentExecution.class);
        CurrentUser user = new CurrentUser(7L, "u@example.com", "u", 1L, UserRole.MEMBER);
        when(caller.user()).thenReturn(user);
        when(caller.originExecution()).thenReturn(origin);
        when(origin.conversationId()).thenReturn(10L);
        when(control.status(user)).thenReturn(AgentControlStatus.ALLOWED);
        when(access.turn(caller)).thenReturn(Optional.empty());
        when(tabs.current(7L)).thenReturn(Optional.of(new CdpTarget("T1", "", "https://login.example.com/")));
        SimpleAuthEntryCheck entryCheck = mock(SimpleAuthEntryCheck.class);
        Map<String, Object> refused = Map.of("isError", true, "content", List.of(Map.of("type", "text", "text", SimpleAuthEntryCheck.REFUSED)));
        when(entryCheck.check(caller, "T1", "e5")).thenReturn(SimpleAuthEntryVerdict.refused(refused));
        McpBrowserSimpleAuthRequestTool tool = new McpBrowserSimpleAuthRequestTool(control, access, tabs, requests, new SavedLoginProperties(true, true),
            entryCheck);

        assertThat(tool.request(caller, new SimpleAuthCall(new SimpleAuthRequest(List.of(), List.of(), null, "e5"), null))).isEqualTo(refused);

        verifyNoInteractions(requests);
    }


    @Test
    @DisplayName("모르는 인자, 모르는 종류, 요소 번호가 아닌 글, 빈 앱 목록, 칸에 적은 값은 거절한다")
    void rejectsMalformedArguments() {
        assertThat(call("{\"apps\": [\"e1\"], \"fields\": [], \"submit\": \"e2\", \"tab_id\": \"T1\"}")).isEmpty();
        assertThat(call("{\"apps\": [\"e1\"], \"fields\": [{\"ref\": \"e3\", \"kind\": \"password\"}], \"submit\": \"e2\"}")).isEmpty();
        assertThat(call("{\"apps\": [\"#app\"], \"fields\": [], \"submit\": \"e2\"}")).isEmpty();
        assertThat(call("{\"apps\": [], \"fields\": [], \"submit\": \"e2\"}")).isEmpty();
        assertThat(call("{\"apps\": [\"e1\"], \"fields\": [{\"ref\": \"e3\", \"kind\": \"name\", \"value\": \"가짜이름\"}], \"submit\": \"e2\"}")).isEmpty();
        assertThat(call("{\"apps\": [\"e1\"], \"fields\": []}")).isEmpty();
    }


    @Test
    @DisplayName("설정으로 꺼 둔 동안에는 도구를 내보이지 않고, 불러도 화면을 읽지 않고 거절한다")
    void refusesWhileSwitchedOff() {
        SimpleAuthRequests requests = mock(SimpleAuthRequests.class);
        McpBrowserSimpleAuthRequestTool tool = new McpBrowserSimpleAuthRequestTool(null, null, null, requests, new SavedLoginProperties(true, false), null);

        Map<String, Object> result = tool.request(mock(McpCaller.class),
            new SimpleAuthCall(new SimpleAuthRequest(List.of("e1"), List.of(), "e2", null), null));

        assertThat(tool.enabled()).isFalse();
        assertThat(tool.definitions()).isEmpty();
        assertThat(result.get("isError")).isEqualTo(true);
        verifyNoInteractions(requests);
    }


    @Test
    @DisplayName("도구 정의는 값 인자를 받지 않고 종류를 정해진 목록으로 묶는다")
    void definesNoValueArguments() {
        McpBrowserSimpleAuthRequestTool tool = new McpBrowserSimpleAuthRequestTool(null, null, null, null, new SavedLoginProperties(true, true), null);

        String definition = JSON.writeValueAsString(tool.definitions().get(0));

        assertThat(tool.enabled()).isTrue();
        assertThat(definition).contains("\"additionalProperties\":false", "rrn_back", "carrier").doesNotContain("\"value\"");
    }


    @Test
    @DisplayName("간편인증으로 로그인해 달라는 일이면 로그인 알림 도구 대신 화면을 열어 읽고 이 도구를 부르라고 하고, 로그인 화면에서 막히는 탭과 앱 단추는 누르지 말고 여는 탭을 entry 에 적으라고 도구 설명이 알린다. 빠지면 비서가 아이디 로그인 카드 길로 가 간편인증 카드를 띄우지 않는다")
    void descriptionRoutesSimpleAuthLogin() {
        McpBrowserSimpleAuthRequestTool tool = new McpBrowserSimpleAuthRequestTool(null, null, null, null, new SavedLoginProperties(true, true), null);

        String description = JSON.valueToTree(tool.definitions().get(0)).path("description").asString();

        assertThat(description).contains("간편인증(민간 인증서 포함)으로 로그인해 달라고 하면 browser_login_needed 를 부르지 않고", "browser_page_open",
            "browser_page_read", "간편인증 탭이나 인증 앱 단추를 직접 누르지 않고", "entry 에 적는다", "entry 만 적어 부른다");
    }
}
