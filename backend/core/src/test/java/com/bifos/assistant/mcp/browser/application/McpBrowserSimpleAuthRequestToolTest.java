package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.browser.application.dto.SimpleAuthCall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.SimpleAuthRequests;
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
        McpBrowserSimpleAuthRequestTool tool = new McpBrowserSimpleAuthRequestTool(null, null, null, requests, new SavedLoginProperties(true, false));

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
        McpBrowserSimpleAuthRequestTool tool = new McpBrowserSimpleAuthRequestTool(null, null, null, null, new SavedLoginProperties(true, true));

        String definition = JSON.writeValueAsString(tool.definitions().get(0));

        assertThat(tool.enabled()).isTrue();
        assertThat(definition).contains("\"additionalProperties\":false", "rrn_back", "carrier").doesNotContain("\"value\"");
    }


    @Test
    @DisplayName("간편인증으로 로그인해 달라는 일이면 로그인 알림 도구 대신 화면을 열어 읽고 이 도구를 부르라고 도구 설명이 알린다. 빠지면 비서가 아이디 로그인 카드 길로 가 간편인증 카드를 띄우지 않는다")
    void descriptionRoutesSimpleAuthLogin() {
        McpBrowserSimpleAuthRequestTool tool = new McpBrowserSimpleAuthRequestTool(null, null, null, null, new SavedLoginProperties(true, true));

        String description = JSON.valueToTree(tool.definitions().get(0)).path("description").asString();

        assertThat(description).contains("간편인증(민간 인증서 포함)으로 로그인해 달라고 하면 browser_login_needed 를 부르지 않고", "browser_page_open",
            "browser_page_read");
    }
}
