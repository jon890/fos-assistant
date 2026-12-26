package com.bifos.assistant.mcp.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.mcp.browser.application.HandoffShownCodes;
import com.bifos.assistant.mcp.browser.application.dto.ShownCode;
import com.bifos.assistant.mcp.application.McpApprovalResumeTool;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.McpToolCatalog;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.application.dto.PaymentTabResult;
import com.bifos.assistant.mcp.application.dto.ScreenTarget;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import com.bifos.assistant.mcp.application.port.SimpleAuthRequests;
import com.bifos.assistant.mcp.tool.payment.application.McpPaymentTools;
import com.bifos.assistant.mcp.tool.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.mcp.tool.knowledge.application.LinkedRecordWrites;
import com.bifos.assistant.mcp.toollist.application.McpToolListSessions;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.boot.info.BuildProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.QueryTimeoutException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 결제 도구 {@code browser_handoff}, {@code payment_orders_report} 와 옛 이름 {@code payment_handoff} 가 모델에게 보이는 모습이다. 이름, 설명, 스키마와,
 * 부른 결과의 칸 이름과 글, 포트에 넘긴 값을 {@code resources/mcp/payment} 의 파일과 견준다. JSON 칸의 순서는 보지 않는다.
 *
 * <p>글이나 칸을 일부러 바꾸면 그 파일의 같은 자리를 함께 고친다. 파일은 입력과 결과를 타입으로 바꾸기 전의 코드가 준 값에서 시작했다.
 */
class PaymentToolContractTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String HANDOFF = "browser_handoff";
    private static final String OLD_HANDOFF = "payment_handoff";
    private static final String REPORT = "payment_orders_report";
    private static final String LOOKUP = "11111111-2222-3333-4444-555555555555";
    private static final Map<String, Object> STOPPED = McpToolService.jsonFailure(Map.of("status", "stopped", "message", "사람이 화면을 쓰고 있다."),
        ToolFailureText.alternative("stopped", "기다린다"));


    @Test
    @DisplayName("결제 도구 둘의 이름과 설명, 스키마가 타입으로 바꾸기 전과 같다")
    void keepsDefinitions() {
        Map<String, Object> found = new LinkedHashMap<>();
        catalog().tools().stream().filter(tool -> List.of(HANDOFF, REPORT, OLD_HANDOFF).contains((String)tool.get("name")))
            .forEach(tool -> found.put((String)tool.get("name"), tool));

        assertThat(JSON.<JsonNode>valueToTree(found)).isEqualTo(golden("definitions"));
    }


    @Test
    @DisplayName("결제 도구 둘은 목록에서 타입으로 바꾸기 전과 같은 자리에 있다")
    void keepsPlacesInList() {
        List<String> names = catalog().tools().stream().map(tool -> (String)tool.get("name")).toList();

        assertThat(names).containsSequence("agent_ask_answer", HANDOFF, REPORT, "follow_up_propose").doesNotHaveDuplicates();
    }


    @TestFactory
    @DisplayName("부른 결과의 칸 이름과 글, 포트에 넘긴 값이 타입으로 바꾸기 전과 같다")
    Stream<DynamicTest> keepsResults() {
        JsonNode expected = golden("results");
        Map<String, Case> cases = cases();
        assertThat(expected.propertyNames()).containsExactlyInAnyOrderElementsOf(cases.keySet());
        return cases.entrySet().stream().map(entry -> dynamicTest(entry.getKey(),
            () -> assertThat(entry.getValue().run()).isEqualTo(expected.get(entry.getKey()))));
    }


    /** 도구 하나를 부르는 경우다. */
    private record Case(String tool, String arguments, Consumer<Calls> setUp) {

        private JsonNode run() {
            var calls = new Calls();
            setUp.accept(calls);
            return calls.call(tool, arguments);
        }
    }


    private static Map<String, Case> cases() {
        Map<String, Case> cases = new LinkedHashMap<>();
        screenCases(cases);
        paymentCases(cases);
        reportCases(cases);
        lineCases(cases);
        for (String tool : List.of(HANDOFF, OLD_HANDOFF, REPORT)) {
            cases.put("살펴보기에서 부르면 거절 " + tool, new Case(tool, "{}", calls -> when(calls.checks.checkOf(any())).thenReturn(Optional.of(mock(ProactiveCheck.class)))));
        }
        return cases;
    }


    private static void screenCases(Map<String, Case> cases) {
        for (String type : List.of("human_check", "captcha", "identity", "unknown_screen", "no_progress", "user_asked")) {
            cases.put("화면 넘김 " + type, new Case(HANDOFF, screen(type, "\"message\":\" 화면을 풀어 주세요 \",\"reason\":\" 단추가 듣지 않는다 \""), calls -> {
            }));
        }
        cases.put("이미 열린 카드", new Case(HANDOFF, screen("captcha", "\"message\":null,\"reason\":null"), calls -> calls.handsOver(BrowserTabRequests.ScreenHandoff.ALREADY_OPEN)));
        cases.put("빈 글은 없는 것", new Case(HANDOFF, screen("captcha", "\"message\":\"  \",\"reason\":\"\""), calls -> {
        }));
        cases.put("같은 화면을 두 번 넘김", new Case(HANDOFF, screen("captcha", null), calls -> calls.handsOver(BrowserTabRequests.ScreenHandoff.LIMIT)));
        cases.put("카드를 보일 대화가 없음", new Case(HANDOFF, screen("captcha", null), calls -> calls.handsOver(BrowserTabRequests.ScreenHandoff.NO_CONVERSATION)));
        cases.put("인증 요청이 갔는지 모르는 화면", new Case(HANDOFF, screen("identity", null), Calls::unconfirmed));
        cases.put("사람이 없는 화면 넘김", new Case(HANDOFF, screen("captcha", null), calls -> when(calls.origin.unattended()).thenReturn(true)));
        for (ScreenTarget.Refusal refusal : ScreenTarget.Refusal.values()) {
            cases.put("화면 거절 " + refusal, new Case(HANDOFF, screen("captcha", null),
                calls -> when(calls.browser.screenTarget(any(), any())).thenReturn(ScreenTarget.refused(refusal))));
        }
        cases.put("막힌 까닭이 없음", new Case(HANDOFF, screen("no_progress", "\"message\":\"화면을 봐 주세요\""), calls -> {
        }));
        cases.put("사람이 할 일이 없음", new Case(HANDOFF, screen("unknown_screen", "\"reason\":\"단추가 없다\""), calls -> {
        }));
        cases.put("읽기만 하는 범위", new Case(HANDOFF, screen("captcha", null), calls -> when(calls.browser.screenHandoffScope(any())).thenReturn(Optional.of(STOPPED))));
        cases.put("화면을 읽다 멈춤", new Case(HANDOFF, screen("captcha", null),
            calls -> when(calls.browser.screenTarget(any(), any())).thenReturn(new ScreenTarget(null, null, STOPPED))));
        cases.put("화면 넘김 중 서버 실패", new Case(HANDOFF, screen("captcha", null),
            calls -> when(calls.browser.screenTarget(any(), any())).thenThrow(new QueryTimeoutException("private-data"))));
        cases.put("격리 실행의 화면 넘김", new Case(HANDOFF, screen("captcha", null), Calls::synthetic));
        cases.put("빈 tab", new Case(HANDOFF, "{\"type\":\"captcha\",\"tab\":\"\"}", calls -> {
        }));
        cases.put("상한 길이의 글", new Case(HANDOFF, screen("captcha", "\"message\":\"" + "가".repeat(200) + "\""), calls -> {
        }));
        Map<String, String> malformed = new LinkedHashMap<>();
        malformed.put("화면 넘김에 stage", screen("captcha", "\"stage\":null"));
        malformed.put("화면 넘김에 order", screen("captcha", "\"order\":null"));
        malformed.put("긴 message", screen("captcha", "\"message\":\"" + "가".repeat(201) + "\""));
        malformed.put("긴 reason", screen("captcha", "\"reason\":\"" + "가".repeat(201) + "\""));
        malformed.put("글이 아닌 message", screen("captcha", "\"message\":1"));
        malformed.put("모르는 칸", screen("captcha", "\"note\":\"x\""));
        malformed.put("긴 tab", "{\"type\":\"captcha\",\"tab\":\"" + "t".repeat(201) + "\"}");
        malformed.put("tab 이 없음", "{\"type\":\"captcha\"}");
        malformed.put("type 이 없음", "{\"tab\":\"current\"}");
        malformed.put("type 이 글이 아님", "{\"type\":1,\"tab\":\"current\"}");
        malformed.put("모르는 type", screen("anything", null));
        malformed.put("대문자 type", screen("CAPTCHA", null));
        malformed.put("넘기기 인자가 비었음", "{}");
        malformed(cases, HANDOFF, malformed);
    }


    private static void paymentCases(Map<String, Case> cases) {
        cases.put("결제 인증 넘김", new Case(HANDOFF, payment("VERIFY", null), calls -> {
        }));
        cases.put("인증 요청이 갔는지 모르는 결제 인증", new Case(HANDOFF, payment("VERIFY", null), Calls::unconfirmed));
        cases.put("결제 인증 화면이 아님", new Case(HANDOFF, payment("VERIFY", null),
            calls -> when(calls.browser.choiceVerification(any(), any())).thenReturn(new PaymentTabResult(null, "결제 인증 화면이 아니다."))));
        cases.put("결제 인증을 읽다 멈춤", new Case(HANDOFF, payment("VERIFY", null),
            calls -> when(calls.browser.choiceVerification(any(), any())).thenReturn(new PaymentTabResult(null, null, STOPPED))));
        cases.put("주문서는 거절", new Case(HANDOFF, payment("ORDER_SHEET", "\"order\":{\"product\":\"두유\",\"options\":[],\"quantity\":2,\"differentOrder\":true}"), calls -> {
        }));
        cases.put("주문서를 읽다 멈춤", new Case(HANDOFF, payment("ORDER_SHEET", "\"order\":null"),
            calls -> when(calls.browser.paymentTab(any())).thenReturn(new PaymentTabResult(null, null, STOPPED))));
        cases.put("사람이 없는 결제 넘김", new Case(HANDOFF, payment("VERIFY", null), Calls::unattendedRoot));
        cases.put("격리 실행의 결제 넘김", new Case(HANDOFF, payment("VERIFY", null), Calls::synthetic));
        Map<String, String> malformed = new LinkedHashMap<>();
        malformed.put("stage 가 없음", "{\"type\":\"payment\",\"tab\":\"current\"}");
        malformed.put("stage 가 null", "{\"type\":\"payment\",\"tab\":\"current\",\"stage\":null}");
        malformed.put("모르는 stage", payment("DONE", null));
        malformed.put("결제에 message", payment("VERIFY", "\"message\":null"));
        malformed.put("결제에 reason", payment("VERIFY", "\"reason\":null"));
        malformed.put("order 의 모르는 칸", payment("VERIFY", "\"order\":{\"price\":1}"));
        malformed.put("order 가 객체가 아님", payment("VERIFY", "\"order\":[]"));
        malformed.put("order 의 수량이 0", payment("VERIFY", "\"order\":{\"quantity\":0}"));
        malformed.put("order 의 옵션이 글이 아님", payment("VERIFY", "\"order\":{\"options\":[1]}"));
        malformed.put("order 의 다른 주문 표시가 null", payment("VERIFY", "\"order\":{\"differentOrder\":null}"));
        malformed(cases, HANDOFF, malformed);
        cases.put("옛 이름", new Case(OLD_HANDOFF, "{\"tab\":\"current\",\"stage\":\"ORDER_SHEET\"}", calls -> {
        }));
        cases.put("옛 이름에 모르는 칸", new Case(OLD_HANDOFF, "{\"anything\":1}", calls -> {
        }));
    }


    private static void reportCases(Map<String, Case> cases) {
        Map<String, String> accepted = new LinkedHashMap<>();
        accepted.put("번호 없는 보고", "{\"readable\":true,\"orders\":[]}");
        accepted.put("번호가 null 인 보고", "{\"lookupId\":null,\"readable\":false,\"orders\":[]}");
        accepted.put("번호 있는 보고", "{\"lookupId\":\"" + LOOKUP + "\",\"readable\":true,\"orders\":[{\"source\":\"ORDERS\"}]}");
        accepted.put("두 내역을 읽은 보고", "{\"lookupId\":\"" + LOOKUP + "\",\"readable\":true,\"ordersReadable\":true,\"paymentsReadable\":true,\"orders\":[]}");
        accepted.put("한 내역만 읽은 보고", "{\"lookupId\":\"" + LOOKUP + "\",\"readable\":false,\"ordersReadable\":true,\"paymentsReadable\":false,\"orders\":[]}");
        accepted.put("쉰 줄 보고", report("{\"source\":\"ORDERS\"}" + ",{\"source\":\"PAYMENTS\"}".repeat(49)));
        accepted.forEach((name, arguments) -> cases.put(name, new Case(REPORT, arguments, calls -> {
        })));
        cases.put("사람이 없는 보고", new Case(REPORT, "{\"readable\":true,\"orders\":[]}", Calls::unattendedRoot));
        cases.put("사람이 없는 두 내역 보고", new Case(REPORT, accepted.get("두 내역을 읽은 보고"), Calls::unattendedRoot));
        cases.put("격리 실행의 보고", new Case(REPORT, "{\"readable\":true,\"orders\":[]}", Calls::synthetic));
        Map<String, String> malformed = new LinkedHashMap<>();
        malformed.put("번호의 모양이 틀림", "{\"lookupId\":\"none\",\"readable\":true,\"orders\":[]}");
        malformed.put("번호가 글이 아님", "{\"lookupId\":1,\"readable\":true,\"orders\":[]}");
        malformed.put("번호 없이 읽기 표시", "{\"readable\":true,\"ordersReadable\":true,\"paymentsReadable\":true,\"orders\":[]}");
        malformed.put("번호 없이 읽기 표시가 null", "{\"readable\":true,\"ordersReadable\":null,\"orders\":[]}");
        malformed.put("읽기 표시가 하나", "{\"lookupId\":\"" + LOOKUP + "\",\"readable\":true,\"ordersReadable\":true,\"orders\":[]}");
        malformed.put("읽기 표시가 null", "{\"lookupId\":\"" + LOOKUP + "\",\"readable\":true,\"ordersReadable\":true,\"paymentsReadable\":null,\"orders\":[]}");
        malformed.put("읽기 표시가 어긋남", "{\"lookupId\":\"" + LOOKUP + "\",\"readable\":true,\"ordersReadable\":true,\"paymentsReadable\":false,\"orders\":[]}");
        malformed.put("readable 이 없음", "{\"orders\":[]}");
        malformed.put("readable 이 글", "{\"readable\":\"true\",\"orders\":[]}");
        malformed.put("orders 가 없음", "{\"readable\":true}");
        malformed.put("orders 가 목록이 아님", "{\"readable\":true,\"orders\":{}}");
        malformed.put("쉰한 줄", report("{\"source\":\"ORDERS\"}" + ",{\"source\":\"ORDERS\"}".repeat(50)));
        malformed.put("보고의 모르는 칸", "{\"readable\":true,\"orders\":[],\"note\":1}");
        malformed(cases, REPORT, malformed);
    }


    private static void lineCases(Map<String, Case> cases) {
        Map<String, String> lines = new LinkedHashMap<>();
        lines.put("줄의 모든 칸", line("\"product\":\"두유\",\"amountKrw\":18900,\"quantity\":2,\"orderedAt\":\"2026-12-26 04:23\",\"status\":\"결제완료\",\"orderKey\":\"A-1\","
            + "\"options\":[\"빨강\"],\"amountKind\":\"CHARGE\""));
        lines.put("줄의 모든 칸이 null", line("\"product\":null,\"amountKrw\":null,\"quantity\":null,\"orderedAt\":null,\"orderedOn\":null,\"status\":null,\"orderKey\":null,\"options\":null"));
        lines.put("줄의 빈 글", line("\"product\":\" \",\"status\":\"\",\"orderKey\":\"\",\"orderedAt\":\" \",\"orderedOn\":\"\""));
        lines.put("줄의 앞뒤 빈칸은 남김", line("\"product\":\" 두유 \""));
        lines.put("줄의 빈 옵션", line("\"options\":[],\"amountKind\":\"ORDER_TOTAL\""));
        lines.put("시간대가 있는 시각", line("\"orderedAt\":\"2026-12-26T04:23:11Z\""));
        lines.put("시각과 날짜", line("\"orderedAt\":\"2026-12-26T04:23\",\"orderedOn\":\"2026-12-26\""));
        lines.put("날짜만", line("\"orderedOn\":\" 2026-12-26 \""));
        lines.put("int 를 넘는 수량", line("\"quantity\":3000000000"));
        lines.put("0 원", line("\"amountKrw\":0"));
        lines.put("상한 금액", line("\"amountKrw\":2147483647000"));
        lines.forEach((name, line) -> cases.put(name, new Case(REPORT, report(line), calls -> {
        })));
        Map<String, String> malformed = new LinkedHashMap<>();
        malformed.put("날짜만 있는 시각", "{\"source\":\"ORDERS\"}," + line("\"orderedAt\":\"2026-12-26\""));
        malformed.put("읽을 수 없는 시각", line("\"orderedAt\":\"어제 오후\""));
        malformed.put("읽을 수 없는 날짜", line("\"orderedOn\":\"12월 26일\""));
        malformed.put("시각이 틀린 줄의 다른 칸도 틀림", line("\"orderedAt\":\"어제\",\"quantity\":0"));
        malformed.put("앞 줄의 칸이 틀리고 뒤 줄의 시각이 틀림", line("\"quantity\":0") + "," + line("\"orderedAt\":\"어제\""));
        malformed.put("글이 아닌 시각", line("\"orderedAt\":1"));
        malformed.put("source 가 없음", "{\"product\":\"두유\"}");
        malformed.put("모르는 source", "{\"source\":\"CARD\"}");
        malformed.put("source 가 null", "{\"source\":null}");
        malformed.put("모르는 amountKind", line("\"amountKind\":\"TOTAL\""));
        malformed.put("amountKind 가 null", line("\"amountKind\":null"));
        malformed.put("음수 금액", line("\"amountKrw\":-1"));
        malformed.put("소수 금액", line("\"amountKrw\":1.5"));
        malformed.put("상한 넘는 금액", line("\"amountKrw\":2147483647001"));
        malformed.put("0 개", line("\"quantity\":0"));
        malformed.put("긴 상품 이름", line("\"product\":\"" + "가".repeat(201) + "\""));
        malformed.put("긴 주문 구별 표식", line("\"orderKey\":\"" + "가".repeat(201) + "\""));
        malformed.put("빈 옵션 이름", line("\"options\":[\" \"]"));
        malformed.put("옵션 열한 개", line("\"options\":[\"a\"" + ",\"a\"".repeat(10) + "]"));
        malformed.put("옵션이 목록이 아님", line("\"options\":\"빨강\""));
        malformed.put("줄의 모르는 칸", line("\"price\":1"));
        malformed.put("줄이 객체가 아님", "\"ORDERS\"");
        malformed.replaceAll((name, line) -> report(line));
        malformed(cases, REPORT, malformed);
    }


    private static void malformed(Map<String, Case> cases, String tool, Map<String, String> arguments) {
        arguments.forEach((name, given) -> assertThat(cases.put("인자 오류: " + name, new Case(tool, given, calls -> {
        }))).isNull());
    }


    private static String screen(String type, String fields) {
        return "{\"type\":\"" + type + "\",\"tab\":\"current\"" + (fields == null ? "" : "," + fields) + "}";
    }


    private static String payment(String stage, String fields) {
        return "{\"type\":\"payment\",\"tab\":\"current\",\"stage\":\"" + stage + "\"" + (fields == null ? "" : "," + fields) + "}";
    }


    private static String line(String fields) {
        return "{\"source\":\"ORDERS\"," + fields + "}";
    }


    private static String report(String lines) {
        return "{\"readable\":true,\"orders\":[" + lines + "]}";
    }


    private static McpToolCatalog catalog() {
        return TestToolCatalogs.catalog(LiveProperties.fixed(DelegationProperties.class,
            new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 1000, Duration.ofSeconds(20), Duration.ZERO)));
    }


    private static JsonNode golden(String name) {
        try (InputStream in = new ClassPathResource("mcp/payment/" + name + ".json").getInputStream()) {
            return JSON.readTree(in);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }


    /** 결제 도구를 {@code tools/call} 로 부르는 자리다. 도구가 쓰는 서비스는 가짜이고 도구와 컨트롤러는 실제다. */
    private static final class Calls {
        private final CurrentUser user = new CurrentUser(7L, "user@example.com", "사용자", 1L, UserRole.MEMBER);
        private final AgentExecution origin = mock(AgentExecution.class);
        private final McpBrowserTabTools browser = mock(McpBrowserTabTools.class);
        private final PaymentHandoffs handoffs = mock(PaymentHandoffs.class);
        private final BrowserTabRequests requests = mock(BrowserTabRequests.class);
        private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
        private final SimpleAuthRequests simpleAuths = mock(SimpleAuthRequests.class);
        private final ProactiveCheckGuard checks = mock(ProactiveCheckGuard.class);


        private Calls() {
            when(origin.id()).thenReturn(42L);
            when(origin.treeRootId()).thenReturn(null);
            when(origin.hermesSessionId()).thenReturn("hermes-session");
            when(browser.screenHandoffScope(any())).thenReturn(Optional.empty());
            when(browser.screenTarget(any(), any())).thenReturn(new ScreenTarget("TAB1", null));
            when(browser.choiceVerification(any(), any())).thenReturn(new PaymentTabResult("TAB1", null));
            when(browser.paymentTab(any())).thenReturn(new PaymentTabResult(null, "이 도구로는 결제 화면을 넘기지 않는다."));
            when(browser.paymentNext(any())).thenReturn("되는 넘기기 방법.");
            when(browser.handoffSite(any(), any())).thenReturn(Optional.empty());
            when(checks.checkOf(any())).thenReturn(Optional.empty());
            when(handoffs.report(any(), any(), any(), anyBoolean(), any())).thenReturn("한 표시 보고를 받았다.");
            when(handoffs.report(any(), any(), any(), anyBoolean(), any(), any(), any())).thenReturn("두 표시 보고를 받았다.");
            handsOver(BrowserTabRequests.ScreenHandoff.OPENED);
        }


        private void handsOver(BrowserTabRequests.ScreenHandoff result) {
            when(requests.handOffScreen(any(), any(), any(), any(), any(), any(), anyBoolean())).thenReturn(result);
        }


        private void unconfirmed() {
            when(browser.handoffSite(any(), any())).thenReturn(Optional.of("example.com"));
            when(simpleAuths.unconfirmedAt(user, "example.com")).thenReturn(Optional.of(Instant.parse("2026-12-25T01:02:03.456Z")));
        }


        private void unattendedRoot() {
            var root = mock(AgentExecution.class);
            when(root.unattended()).thenReturn(true);
            when(origin.treeRootId()).thenReturn(9L);
            when(executions.findById(9L)).thenReturn(Optional.of(root));
        }


        private void synthetic() {
            when(origin.hermesSessionId()).thenReturn(RunSession.syntheticSession(RunSession.newQualitySessionId(UUID.fromString(LOOKUP))));
        }


        /** 도구 하나를 부른 결과와, 포트에 넘긴 값이다. */
        private JsonNode call(String tool, String arguments) {
            var time = new ServiceTimeProperties("Asia/Seoul");
            HandoffShownCodes shownCodes = mock(HandoffShownCodes.class);
            when(shownCodes.before(any(), any(), any(), anyBoolean())).thenReturn(new ShownCode(Optional.empty(), Optional.empty()));
            var tools = new McpPaymentTools(browser, handoffs, requests, executions, shownCodes, simpleAuths, time);
            var callers = mock(McpCallerResolver.class);
            when(callers.resolve(any(), any(), any())).thenReturn(new McpCaller(user, origin, new McpCallContext("fos-root", "fos-root", "call_1"), false));
            var controller = new McpController(new McpToolService(catalog()), mock(WorkMembership.class), callers, mock(McpApprovalResumeTool.class),
                mock(McpTaskCalls.class), mock(LinkedRecordWrites.class), mock(McpBrowserTabCalls.class), mock(McpAskCalls.class),
                TestToolCatalogs.registry(tools), checks, mock(PurchaseCandidates.class), mock(PurchaseRequests.class),
                mock(BuildProperties.class), mock(McpToolListSessions.class), JSON);

            ObjectNode given = (ObjectNode)JSON.readTree(arguments);
            given.putObject(McpCallContext.FIELD).put("sig", "signed");
            ObjectNode request = JSON.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
            request.putObject("params").put("name", tool).set("arguments", given);
            JsonNode result = JSON.valueToTree(controller.handle(null, null, new McpPrincipal(1L, "assistant", "hash"), request).getBody());

            ObjectNode seen = JSON.createObjectNode();
            seen.set("isError", result.at("/result/isError"));
            seen.set("text", parsed(result.at("/result/content/0/text").stringValue()));
            var handed = seen.putArray("handed");
            // 이미 넘긴 탭인지 묻는 읽기는 넘긴 값이 아니라 뺀다
            Stream.of(handoffs, requests).flatMap(port -> mockingDetails(port).getInvocations().stream())
                .filter(call -> !"handedOff".equals(call.getMethod().getName()))
                .forEach(call -> handed.add(call.getMethod().getName() + Stream.of(call.getArguments()).map(value -> value == user ? "user" : String.valueOf(value)).toList()));
            return seen;
        }


        /** JSON 으로 답한 글은 칸의 순서를 보지 않게 풀어 둔다. */
        private static JsonNode parsed(String text) {
            try {
                return JSON.readTree(text);
            } catch (JacksonException ex) {
                return JSON.getNodeFactory().stringNode(text);
            }
        }
    }
}
