package com.bifos.assistant.mcp.presentation;

import com.bifos.assistant.mcp.browser.application.dto.MoneyPress;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.McpBrowserLoginNeededTool;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.port.SyntheticBrowser;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import java.util.function.Supplier;
import java.util.UUID;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import org.junit.jupiter.params.provider.CsvSource;
import java.io.IOException;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import com.bifos.assistant.mcp.browser.application.McpBrowserSimpleAuthRequestTool;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.McpToolService;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.when;

import java.util.List;
import com.bifos.assistant.browser.application.dto.PageStep;
import tools.jackson.databind.json.JsonMapper;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.browser.application.LoginBoundary;
import com.bifos.assistant.mcp.browser.application.service.ScreenReadReceipts;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import java.time.Clock;
import com.bifos.assistant.mcp.domain.BrowserScreenTools;
import java.util.Map;
import java.util.HashSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class McpBrowserTabCallsTest {
    @Test
    @DisplayName("격리 문항의 제출은 모의 탭만 사용하고 실제 제출 도구에는 전달하지 않는다")
    void submitsOnlyToSyntheticBrowser() {
        var json = JsonMapper.builder().build();
        var real = mock(McpBrowserTabTools.class);
        var synthetic = mock(SyntheticBrowser.class);
        var calls = new McpBrowserTabCalls(real, null, null, null, null, null, new McpBrowserTabDefinitions(), synthetic, null, mock(ScreenReadReceipts.class));
        var caller = mock(McpCaller.class);
        var run = mock(AgentExecution.class);
        when(caller.originExecution()).thenReturn(run);
        when(run.hermesSessionId()).thenReturn(RunSession.syntheticSession(RunSession.newQualitySessionId(UUID.randomUUID())));
        var request = json.readTree("""
            {"steps":[{"action":"click","ref":"e1"}],"purchase":true,
            "submission":{"offerId":"00000000-0000-4000-8000-000000000010","revision":4,"product":"컵",
            "store":"가게","options":["흰색"],"matchedOptions":["색 흰색"],"quantity":1,"pointsKrw":0,"orderTotalKrw":18900,"chargeKrw":18900}}
            """);
        var click = PageStep.click("e1");
        var order = McpBrowserTabCalls.order(request.path("submission"), List.of(click)).orElseThrow();
        var answer = Map.<String, Object>of("status", "verification_required");
        when(synthetic.submit(caller, click, order)).thenReturn(answer);

        assertThat(calls.act(caller, request)).isEqualTo(answer);
        verify(synthetic).submit(caller, click, order);
        verifyNoInteractions(real);
    }


    @Test
    @DisplayName("주문 합계를 읽지 못했다는 제출은 상품 금액이 있을 때만 비교할 금액이 있는 것으로 본다")
    void readsUnknownTotal() {
        var json = JsonMapper.builder().build();
        var click = List.of(PageStep.click("e1"));
        var body = """
            {"offerId":"00000000-0000-4000-8000-000000000010","revision":4,"product":"컵","store":"가게","options":[],"matchedOptions":[],
            "quantity":1,"pointsKrw":0,"orderTotalKrw":%d,"chargeKrw":%d,"totalUnread":%s}""";

        assertThat(McpBrowserTabCalls.order(json.readTree(body.formatted(9900, 9900, true)), click)).hasValueSatisfying(order -> {
            assertThat(order.totalUnread()).isTrue();
            assertThat(order.priced()).isTrue();
        });
        assertThat(McpBrowserTabCalls.order(json.readTree(body.formatted(0, 0, true)), click).orElseThrow().priced()).isFalse();
        assertThat(McpBrowserTabCalls.order(json.readTree(body.formatted(9900, 9900, "1")), click)).isEmpty();
    }


    @Test
    @DisplayName("화면 글이 담길 수 있는 도구의 결과는 모두 경계를 지난다")
    void guardsEveryScreenAnswer() {
        var boundary = mock(LoginBoundary.class);
        var calls = new McpBrowserTabCalls(null, null, null, null, null, null, new McpBrowserTabDefinitions(), null, boundary, mock(ScreenReadReceipts.class));
        var caller = mock(McpCaller.class);
        when(boundary.withoutIdentity(caller, Map.of("content", "화면"))).thenReturn(Map.of("content", "가림"));

        assertThat(McpBrowserTabCalls.SCREEN_ANSWERS).containsAll(BrowserScreenTools.NAMES).contains(McpBrowserTabCalls.LOGIN_NEEDED,
            McpBrowserTabCalls.SIMPLE_AUTH, McpBrowserTabCalls.CONNECT, "browser_handoff").doesNotContain("memory_search");
        assertThat(calls.guarded(caller, McpBrowserTabCalls.ACT, Map.of("content", "화면"))).isEqualTo(Map.of("content", "가림"));
    }


    @Test
    @DisplayName("최종 화면 가리기가 읽기 글, 제목, 요소 또는 번호를 바꾸면 번호를 내지 않는다")
    void onlyIssuesReceiptAfterFinalIdentityMask() {
        var boundary = mock(LoginBoundary.class);
        var receipts = new ScreenReadReceipts(Clock.systemUTC());
        var calls = new McpBrowserTabCalls(null, null, null, null, null, null, new McpBrowserTabDefinitions(), null, boundary, receipts);
        var caller = mock(McpCaller.class, RETURNS_DEEP_STUBS);
        when(caller.user().id()).thenReturn(1L);
        when(caller.executionId()).thenReturn(2L);
        when(caller.originExecution().conversationId()).thenReturn(3L);
        when(caller.originExecution().agentId()).thenReturn(4L);
        when(caller.browserKey()).thenReturn(new BrowserKey(1L, "work"));
        when(caller.context()).thenReturn(new McpCallContext("root", "root", "read", 0L));
        var page = new PageRead(PageReadStatus.OK, "example.com", "이름", "접수됨", false, List.of(), false, "a".repeat(64));
        var screen = new ScreenRead("tab", page, null);
        String original = "{\"status\":\"ok\",\"title\":\"이름\",\"page_text\":\"접수됨\",\"elements\":[{\"label\":\"선택\",\"ref\":\"e1\"}]}";
        var result = McpToolService.success(original);
        when(boundary.withoutIdentity(eq(caller), any(McpToolResult.class))).thenAnswer(call -> call.getArgument(1));
        when(boundary.withoutIdentity(caller, result)).thenReturn(result);
        calls.beginReadReceipt(caller);
        receipts.prepare(caller, screen, original);
        assertThat(calls.guarded(caller, McpBrowserTabCalls.READ, result).toString()).contains("read_receipt");
        assertThat(calls.guarded(caller, McpBrowserTabCalls.READ, result)).isEqualTo(result);

        for (String value : List.of("이름", "접수됨", "선택")) {
            var masked = McpToolService.success(original.replace(value, "[가림]"));
            when(boundary.withoutIdentity(caller, result)).thenReturn(masked);
            calls.beginReadReceipt(caller);
            receipts.prepare(caller, screen, original);
            assertThat(calls.guarded(caller, McpBrowserTabCalls.READ, result)).isEqualTo(masked);
        }
        when(boundary.withoutIdentity(caller, result)).thenReturn(result);
        when(boundary.withoutIdentity(eq(caller), any(McpToolResult.class))).thenAnswer(call -> {
            McpToolResult candidate = call.getArgument(1);
            return new McpToolResult(candidate.text().replace("read_receipt", "가림"), false);
        });
        calls.beginReadReceipt(caller);
        receipts.prepare(caller, screen, original);
        assertThat(calls.guarded(caller, McpBrowserTabCalls.READ, result)).isEqualTo(result);
        calls.endReadReceipt();
    }


    @Test
    @DisplayName("창에 답하는 단계 하나는 번호와 고른 답, 글, 확인하면 생길 일을 그대로 도구에 넘긴다")
    void passesDialogStep() {
        var json = JsonMapper.builder().build();
        var tools = mock(McpBrowserTabTools.class);
        var calls = new McpBrowserTabCalls(tools, null, null, null, null, null, new McpBrowserTabDefinitions(), null, null, mock(ScreenReadReceipts.class));
        var caller = mock(McpCaller.class);
        when(caller.originExecution()).thenReturn(mock(AgentExecution.class));

        calls.act(caller, json.readTree("""
            {"steps":[{"action":"dialog","dialog":3,"accept":true,"text":"장보기"}],"money":{"kind":"none","purchase_button":false,"effect":"이름을 저장한다"}}
            """));
        calls.act(caller, json.readTree("{\"steps\":[{\"action\":\"dialog\",\"dialog\":4,\"accept\":false}]}"));

        verify(tools).answerDialog(caller, 3, true, "장보기", new MoneyPress(MoneyPress.Kind.NONE, false, "이름을 저장한다"));
        verify(tools).answerDialog(caller, 4, false, null, null);
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "[{\"action\":\"dialog\",\"accept\":true}]",
        "[{\"action\":\"dialog\",\"dialog\":3}]",
        "[{\"action\":\"dialog\",\"dialog\":0,\"accept\":true}]",
        "[{\"action\":\"dialog\",\"dialog\":\"3\",\"accept\":true}]",
        "[{\"action\":\"dialog\",\"dialog\":3,\"accept\":\"true\"}]",
        "[{\"action\":\"dialog\",\"dialog\":3,\"accept\":1}]",
        "[{\"action\":\"dialog\",\"dialog\":3,\"accept\":null}]",
        "[{\"action\":\"dialog\",\"dialog\":3.5,\"accept\":true}]",
        "[{\"action\":\"dialog\",\"dialog\":99999999999999999999,\"accept\":true}]",
        "[{\"action\":\"dialog\",\"dialog\":3,\"accept\":true,\"text\":5}]",
        "[{\"action\":\"dialog\",\"dialog\":3,\"accept\":true,\"text\":\"\"}]",
        "[{\"action\":\"dialog\",\"dialog\":3,\"accept\":false,\"text\":\"글\"}]",
        "[{\"action\":\"dialog\",\"dialog\":3,\"accept\":true,\"ref\":\"e1\"}]",
        "[{\"action\":\"dialog\",\"dialog\":3,\"accept\":true},{\"action\":\"click\",\"ref\":\"e1\"}]",
        "[{\"action\":\"click\",\"ref\":\"e1\"},{\"action\":\"dialog\",\"dialog\":3,\"accept\":true}]",
        "[{\"action\":\"dialog\",\"dialog\":3,\"accept\":true}],\"purchase\":true",
        "[{\"action\":\"dialog\",\"dialog\":3,\"accept\":true}],\"submission\":{}",
        "[{\"action\":\"dialog\",\"dialog\":3,\"accept\":true}],\"handoff_required\":true",
        "[{\"action\":\"dialog\",\"dialog\":3,\"accept\":true}],\"money\":{\"kind\":\"none\"}"})
    @DisplayName("번호나 답이 없거나 맞지 않는 요청, 다른 단계나 구매, 넘기기 인자와 섞은 요청은 거절하고 도구에 넘기지 않는다")
    void refusesMalformedDialogStep(String steps) {
        var json = JsonMapper.builder().build();
        var tools = mock(McpBrowserTabTools.class);
        var calls = new McpBrowserTabCalls(tools, null, null, null, null, null, new McpBrowserTabDefinitions(), null, null, mock(ScreenReadReceipts.class));
        var caller = mock(McpCaller.class);
        when(caller.originExecution()).thenReturn(mock(AgentExecution.class));

        assertThat(rejected(() -> calls.act(caller, json.readTree("{\"steps\":" + steps + "}")))).startsWith("invalid_arguments");
        verifyNoInteractions(tools);
    }


    @Test
    @DisplayName("창에 넣을 글은 도구 정의의 상한까지만 받고, 격리 문항의 창 단계는 실제 도구로 가지 않는다")
    void limitsDialogTextAndRefusesSynthetic() throws Exception {
        var json = JsonMapper.builder().build();
        try (var input = new ClassPathResource("mcp/browser-tools.json").getInputStream()) {
            assertThat(json.readTree(input).at("/limits/dialog").intValue()).isEqualTo(McpBrowserTabTools.MAX_DIALOG);
        }
        String step = "{\"steps\":[{\"action\":\"dialog\",\"dialog\":3,\"accept\":true,\"text\":\"%s\"}]}";
        var tools = mock(McpBrowserTabTools.class);
        var synthetic = mock(SyntheticBrowser.class);
        var calls = new McpBrowserTabCalls(tools, null, null, null, null, null, new McpBrowserTabDefinitions(), synthetic, null, mock(ScreenReadReceipts.class));
        var caller = mock(McpCaller.class);
        var run = mock(AgentExecution.class);
        when(caller.originExecution()).thenReturn(run);
        assertThat(rejected(() -> calls.act(caller, json.readTree(step.formatted("가".repeat(501)))))).startsWith("invalid_arguments");
        verifyNoInteractions(tools);
        calls.act(caller, json.readTree(step.formatted("가".repeat(500))));
        verify(tools).answerDialog(caller, 3, true, "가".repeat(500), null);

        when(run.hermesSessionId()).thenReturn(RunSession.syntheticSession(RunSession.newQualitySessionId(UUID.randomUUID())));
        assertThat(rejected(() -> calls.act(caller, json.readTree(step.formatted("글"))))).startsWith("invalid_arguments");
        verifyNoMoreInteractions(tools, synthetic);
    }


    @Test
    @DisplayName("화면 읽기는 찾을 이름을 글자 그대로 넘기고, 빈 이름과 너무 긴 이름, 모르는 인자는 거절한다")
    void readTakesFindAsText() {
        var json = JsonMapper.builder().build();
        var tools = mock(McpBrowserTabTools.class);
        var calls = new McpBrowserTabCalls(tools, null, null, null, null, null, new McpBrowserTabDefinitions(), null, null, mock(ScreenReadReceipts.class));
        var caller = mock(McpCaller.class);
        when(caller.originExecution()).thenReturn(mock(AgentExecution.class));
        var answer = Map.<String, Object>of("isError", false);
        when(tools.find(caller, "H1.*")).thenReturn(answer);
        when(tools.read(caller)).thenReturn(answer);
        when(tools.readOn(caller, "0a1b2c3d-19990")).thenReturn(answer);

        assertThat(calls.read(caller, json.valueToTree(Map.of("text_from", "0a1b2c3d-19990")))).isEqualTo(answer);
        assertThat(calls.read(caller, json.valueToTree(Map.of("find", " H1.* ")))).isEqualTo(answer);
        assertThat(calls.read(caller, json.createObjectNode())).isEqualTo(answer);
        for (var bad : List.of(Map.of("find", " "), Map.of("find", 3), Map.of("find", "가".repeat(81)), Map.of("name", "H11"), Map.of("find", "H11", "name", "x"),
            Map.of("text_from", "19990"), Map.of("text_from", 3), Map.of("text_from", "0a1b2c3d-0"), Map.of("find", "H11", "text_from", "0a1b2c3d-19990"))) {
            assertThat(rejected(() -> calls.read(caller, json.valueToTree(bad)))).as(bad.toString()).startsWith("invalid_arguments");
        }
    }


    @Test
    @DisplayName("결제는 클릭 하나와 읽은 조건만 받고 인증 여부를 생략하면 즉시 결제로 판단하지 않는다")
    void validatesSubmission() {
        var raw = JsonMapper.builder().build().readTree("""
            {"offerId":"00000000-0000-4000-8000-000000000010","revision":4,"product":"컵","store":"가게","options":[],"matchedOptions":[],
            "quantity":1,"pointsKrw":18900,"orderTotalKrw":18900,"chargeKrw":0}
            """);
        var click = PageStep.click("e1");
        assertThat(McpBrowserTabCalls.order(raw, List.of(click)).orElseThrow().humanConfirms()).isNull();
        assertThat(McpBrowserTabCalls.order(raw, List.of(click, click))).isEmpty();
        assertThat(McpBrowserTabCalls.order(raw, List.of(PageStep.type("e1", "1")))).isEmpty();
        assertThat(McpBrowserTabCalls.order(raw.path("unknown"), List.of(click))).isEmpty();
    }


    @Test
    @DisplayName("즉시 결제라는 판단을 보존하고 포인트 사용액은 내려간 주문 합계로 제한한다")
    void readsImmediatePaymentWithReducedTotal() {
        var raw = JsonMapper.builder().build().readTree("""
            {"offerId":"00000000-0000-4000-8000-000000000010","revision":4,"product":"컵","store":"가게","options":[],"matchedOptions":[],
            "quantity":1,"pointsKrw":18900,"orderTotalKrw":18400,"chargeKrw":0,"humanConfirms":false}
            """);
        var order = McpBrowserTabCalls.order(raw, List.of(PageStep.click("e1"))).orElseThrow();
        assertThat(order.pointsKrw()).isEqualTo(18400);
        assertThat(order.humanConfirms()).isFalse();
    }


    @Test
    @DisplayName("안전 표의 모든 화면 도구에 실제 호출 처리가 있다")
    void registersAllScreenTools() {
        var calls = calls(new McpBrowserTabDefinitions());

        assertThat(BrowserScreenTools.RULES.keySet()).allSatisfy(name -> assertThat(calls.screenHandler(name)).as(name).isNotNull());
    }


    @Test
    @DisplayName("공개할 정의에서 빠진 화면 도구는 호출 처리도 등록하지 않는다")
    void registersOnlyPublishedScreenTools() {
        var definitions = mock(McpBrowserTabDefinitions.class);
        when(definitions.leads()).thenReturn(Map.of(BrowserScreenTools.OPEN, "Open the page."));
        var calls = calls(definitions);

        assertThat(calls.screenHandler(BrowserScreenTools.OPEN)).isNotNull();
        assertThat(calls.screenHandler(BrowserScreenTools.READ)).isNull();
        assertThat(calls.screenHandler("browser_page_unlisted")).isNull();
    }


    @Test
    @DisplayName("먼저 살펴보기는 화면 도구 외에도 차례 기다리기와 로그인 알림을 받는다")
    void checkTreeAllowsWaitAndLogin() {
        var extra = new HashSet<>(McpBrowserTabCalls.NAMES);
        assertThat(extra).containsAll(BrowserScreenTools.NAMES);
        extra.removeAll(BrowserScreenTools.NAMES);

        assertThat(extra).containsExactlyInAnyOrder("browser_turn_wait", "browser_login_needed");
    }


    @Test
    @DisplayName("폼 제출, Enter, 좌표, 스크립트, 다른 탭과 임의 요청은 조작 단계로 받지 않는다")
    void rejectsAlternateCommands() {
        var json = JsonMapper.builder().build();
        for (var action : List.of("submit", "Enter", "press", "evaluate", "script", "fetch", "goto")) {
            assertThat(McpBrowserTabCalls.steps(json.valueToTree(List.of(Map.of("ref", "e1", "action", action))))).isEmpty();
        }
        for (var key : List.of("x", "y", "tab_id", "session", "effect", "allowHuman", "url")) {
            assertThat(McpBrowserTabCalls.steps(json.valueToTree(List.of(Map.of("ref", "e1", "action", "click", key, "1"))))).isEmpty();
        }
    }


    @Test
    @DisplayName("로그인 알림의 account 는 url 과 함께일 때만 받아 넘기고, url 없이 account 만 오거나 빈 주소면 인자 오류로 거절한다")
    void loginNeededAccountNeedsUrl() {
        var json = JsonMapper.builder().build();
        var tool = mock(McpBrowserLoginNeededTool.class);
        var calls = new McpBrowserTabCalls(null, null, null, tool, null, null, new McpBrowserTabDefinitions(), null, null, mock(ScreenReadReceipts.class));
        var caller = mock(McpCaller.class);
        when(tool.notify(caller, null, "https://member.example-shop.com/login", "https://www.example-shop.com/my/orders")).thenReturn(Map.of("isError", false));

        var accepted = calls.loginNeeded(caller,
            json.valueToTree(Map.of("url", "https://member.example-shop.com/login", "account", "https://www.example-shop.com/my/orders")));
        var onlyAccount = rejected(() -> calls.loginNeeded(caller, json.valueToTree(Map.of("account", "https://www.example-shop.com/my/orders"))));
        var blank = rejected(() -> calls.loginNeeded(caller, json.valueToTree(Map.of("url", "https://member.example-shop.com/login", "account", " "))));

        assertThat(accepted).isEqualTo(Map.of("isError", false));
        verify(tool).notify(caller, null, "https://member.example-shop.com/login", "https://www.example-shop.com/my/orders");
        assertThat(onlyAccount).startsWith("invalid_arguments");
        assertThat(blank).startsWith("invalid_arguments");
    }


    @Test
    @DisplayName("로그인 알림은 카드 없이 확인만 하라는 check_only 를 더 받지 않는다. 확인할 때의 로그인은 비서가 값 넣기로 한다")
    void loginNeededHasNoCheckOnly() {
        var json = JsonMapper.builder().build();
        var tool = mock(McpBrowserLoginNeededTool.class);
        var calls = new McpBrowserTabCalls(null, null, null, tool, null, null, new McpBrowserTabDefinitions(), null, null, mock(ScreenReadReceipts.class));

        assertThat(rejected(() -> calls.loginNeeded(mock(McpCaller.class), json.valueToTree(Map.of("check_only", true))))).startsWith("invalid_arguments");
        verifyNoMoreInteractions(tool);
    }


    private static McpBrowserTabCalls calls(McpBrowserTabDefinitions definitions) {
        var calls = new McpBrowserTabCalls(null, null, null, null, null, null, definitions, null, null, mock(ScreenReadReceipts.class));
        calls.registerScreenHandlers();
        return calls;
    }


    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"'' | missing_app", "',\"app\":null' | requested", "',\"app\":\"e3\"' | requested"})
    @DisplayName("간편인증의 앱 칸을 빠뜨린 부름만 되묻고, 말하지 않아 null 로 적은 부름은 SDK 를 지나도 빠뜨린 것이 되지 않는다")
    void tellsMissingAppFromNullThroughSdk(String app, String expected) throws IOException {
        var json = JsonMapper.builder().build();
        var simpleAuth = mock(McpBrowserSimpleAuthRequestTool.class);
        when(simpleAuth.request(any(), any())).thenReturn(McpToolService.success("requested"));
        var calls = new McpBrowserTabCalls(null, null, null, null, simpleAuth, null, null, null, null, mock(ScreenReadReceipts.class));
        var server = TestToolCatalogs.server();
        var request = (JSONRPCRequest)server.read("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"a_tool\","
            + "\"arguments\":{\"apps\":[\"e3\"],\"fields\":[],\"submit\":\"e9\"" + app + "}}}");

        var answer = server.answer(request, List.of(Map.of("name", "a_tool", "inputSchema", Map.of("type", "object"))),
            asked -> calls.simpleAuth(mock(McpCaller.class), json.valueToTree(asked).path("arguments")));

        assertThat(json.writeValueAsString(answer)).contains(expected);
    }


    /** 받지 않은 인자의 사유와 모델이 받는 글이다. 받았으면 실패한다. */
    private static String rejected(Supplier<?> call) {
        var rejected = catchThrowableOfType(McpArgumentsRejected.class, call::get);
        assertThat(rejected).isNotNull();
        return rejected.reason() + "\n" + rejected.guide().text();
    }
}
