package com.bifos.assistant.mcp.payment.application;

import com.bifos.assistant.mcp.application.dto.ScreenTarget;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.mcp.application.port.SimpleAuthRequests;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.PaymentTabResult;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.HandoffShownCodes;
import com.bifos.assistant.mcp.browser.application.dto.ShownCode;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 결제 넘기기 도구와 내역 보고 도구가 사람이 지켜보지 않는 실행을 거절하고, 그 밖은 결제 묶음 포트의 결과를 그대로 돌려주는지 고정한다(설계 「비서가 부르는 도구」). */
class McpPaymentToolsTest {
    @Test
    @DisplayName("주문과 결제의 조회 성공 여부와 주문 구별 표식, 옵션, 금액 종류를 함께 받는다")
    void definesChoiceReport() {
        assertThat(McpPaymentTools.reportDefinition(false).toString()).doesNotContain("ordersReadable", "amountKind");
        assertThat(McpPaymentTools.reportDefinition(true).toString()).contains("ordersReadable", "paymentsReadable", "orderKey", "options", "amountKind");
    }


    private static final CurrentUser OWNER = new CurrentUser(7L, "a@example.com", "아빠", 1L, UserRole.MEMBER);
    private static final PaymentHandoffs.Order ORDER = new PaymentHandoffs.Order("가게", "두유", List.of("빨강"), 2, 18900L);

    private final PaymentHandoffs handoffs = mock(PaymentHandoffs.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final McpBrowserTabTools browser = mock(McpBrowserTabTools.class);
    private final BrowserTabRequests requests = mock(BrowserTabRequests.class);
    private final SimpleAuthRequests simpleAuths = mock(SimpleAuthRequests.class);
    private final HandoffShownCodes shownCodes = mock(HandoffShownCodes.class);
    private final McpPaymentTools tools = new McpPaymentTools(browser, handoffs, requests, executions, simpleAuths, new ServiceTimeProperties("Asia/Seoul"),
        shownCodes);


    @Test
    @DisplayName("결제 넘기기 설명은 접수 전환 전에는 결제 단추 앞을 안내하고 전환 뒤에는 맡긴 구매의 인증 화면과 먼저 잡은 좌석의 주문서만 안내한다")
    void handoffDescriptionFollowsIntake() {
        assertThat(McpPaymentTools.handoffDefinition(false).get("description").toString()).contains("결제 단추 앞").doesNotContain("마지막 선택");
        assertThat(McpPaymentTools.handoffDefinition(true).get("description").toString()).contains("마지막 선택", "purchase 제출", "VERIFY",
            "이미 좌석이나 자리를 잡았을 때만 type payment, stage ORDER_SHEET");
        assertThat(McpPaymentTools.handoffDefinition(true).toString()).as("칸 설명도 언제나 주문서를 넘기라고 하지 않는다").doesNotContain("화면 조작으로 멈추지 말고 ORDER_SHEET");
    }


    @Test
    @DisplayName("내역 보고의 시각 칸은 화면에 시각이 보이면 시간대까지 넣고, 날짜 칸은 시각이 없을 때만 넣으라고 설명한다")
    void reportDescribesTimeFields() {
        for (boolean choice : List.of(false, true)) {
            String schema = McpPaymentTools.reportDefinition(choice).toString();
            assertThat(schema).contains("시각이 보이면 반드시 넣는다", "같은 오프셋을 쓴다", "날짜만 보이고 시각이 없을 때만");
        }
    }


    @Test
    @DisplayName("도구가 주문서 표시를 읽지 못해도 사람에게 결제 화면을 넘긴다")
    void handsOffWhenScreenMarkersAreMissing() {
        McpCaller caller = caller(false, null);
        when(browser.paymentTab(caller, "current")).thenReturn(new PaymentTabResult("TAB1", null));
        when(handoffs.open(7L, 5L, "TAB1", PaymentHandoffs.Stage.ORDER_SHEET, ORDER))
            .thenReturn(new PaymentHandoffs.Opened(true, "넘겼다"));

        assertThat(String.valueOf(tools.handoff(caller, "current", PaymentHandoffs.Stage.ORDER_SHEET, ORDER)))
            .contains("넘겼다").doesNotContain("refused");
    }


    @Test
    @DisplayName("사람이 지켜보는 실행의 결제 넘기기는 포트로 넘기고 그 글을 성공으로 돌려준다")
    void handsOffForAttendedRun() {
        McpCaller caller = caller(false, null);
        when(browser.paymentTab(caller, "current")).thenReturn(new PaymentTabResult("TAB1", null));
        when(handoffs.open(7L, 5L, "TAB1", PaymentHandoffs.Stage.ORDER_SHEET, ORDER)).thenReturn(new PaymentHandoffs.Opened(true, "넘겼다"));

        Map<String, Object> result = tools.handoff(caller, "current", PaymentHandoffs.Stage.ORDER_SHEET, ORDER);

        assertThat(String.valueOf(result)).contains("넘겼다").doesNotContain("refused");
    }


    @Test
    @DisplayName("방금 읽은 화면과 현재 문서가 달라지면 결제 넘기기를 만들지 않는다")
    void rejectsChangedDocument() {
        McpCaller caller = caller(false, null);
        when(browser.paymentTab(caller, "current")).thenReturn(new PaymentTabResult(null, "화면이 바뀌었다"));

        assertThat(tools.handoff(caller, "current", PaymentHandoffs.Stage.ORDER_SHEET, ORDER).toString()).contains("refused");
        verifyNoInteractions(handoffs);
    }


    @Test
    @DisplayName("포트가 넘기기를 열지 못하면 그 까닭을 거절로 돌려준다")
    void refusesWhenPortDidNotOpen() {
        McpCaller caller = caller(false, null);
        when(browser.paymentTab(caller, "TAB1")).thenReturn(new PaymentTabResult("TAB1", null));
        when(handoffs.open(7L, 5L, "TAB1", PaymentHandoffs.Stage.VERIFY, null)).thenReturn(new PaymentHandoffs.Opened(false, "대화가 없다"));

        Map<String, Object> result = tools.handoff(caller, "TAB1", PaymentHandoffs.Stage.VERIFY, null);

        assertThat(String.valueOf(result)).contains("refused", "대화가 없다");
    }


    @Test
    @DisplayName("구매 맡김이 없는 결제 넘기기는 새 구매 계획 안내를 돌려준다")
    void refusesWithoutPurchaseGrantUsingPlanNotice() {
        McpCaller caller = caller(false, null);
        String refusal = "이 일에는 구매 맡김이 없어 조작하지 않았다. 사람에게 넘기지 않는다. "
            + "기존 일을 고쳐 이어 가지 말고 agent_delegate_steps 로 새 구매 계획 카드를 만든다. 조건이 갖춰지면 서버가 바로 주문 준비를 시작한다.";
        when(browser.paymentTab(caller, "current")).thenReturn(new PaymentTabResult(null, refusal));

        Map<String, Object> result = tools.handoff(caller, "current", PaymentHandoffs.Stage.VERIFY, null);

        assertThat(String.valueOf(result)).contains("refused", "이 일에는 구매 맡김이 없어", "새 구매 계획 카드");
        verifyNoInteractions(handoffs);
    }


    @Test
    @DisplayName("사람 없음 표시가 있는 실행이나 그 루트가 사람 없음인 실행은 결제 넘기기와 내역 보고를 모두 거절하고 포트를 부르지 않는다")
    void refusesUnattendedRuns() {
        AgentExecution root = mock(AgentExecution.class);
        when(root.unattended()).thenReturn(true);
        when(executions.findById(9L)).thenReturn(Optional.of(root));

        for (McpCaller caller : List.of(caller(true, null), caller(false, 9L))) {
            assertThat(String.valueOf(tools.handoff(caller, "TAB1", PaymentHandoffs.Stage.ORDER_SHEET, ORDER)))
                .contains("refused", McpPaymentTools.UNATTENDED);
            assertThat(String.valueOf(tools.report(caller, UUID.randomUUID(), true, List.of()))).contains("refused");
        }
        verifyNoInteractions(handoffs);
    }


    @Test
    @DisplayName("내역 보고는 기다리던 번호와 읽은 줄을 포트에 그대로 넘기고 포트가 정한 다음 할 일 글을 돌려준다")
    void reportsThroughPort() {
        McpCaller caller = caller(false, null);
        UUID lookupId = UUID.randomUUID();
        var line = new PaymentHandoffs.Line("두유", 18900L, 2, null, null, "ORDERS", "결제완료");
        when(handoffs.report(7L, 5L, lookupId, true, List.of(line))).thenReturn("결제 완료로 닫았다.");

        Map<String, Object> result = tools.report(caller, lookupId, true, List.of(line));

        assertThat(String.valueOf(result)).contains("결제 완료로 닫았다.");
        verify(handoffs).report(7L, 5L, lookupId, true, List.of(line));
    }


    @Test
    @DisplayName("사람이 지켜보는 실행이 진행할 수 없는 화면을 넘기면 지금 화면 탭을 그 type 의 넘기기 종류와 비서 글로 넘기고, 다 했어요를 기다리라고 돌려준다")
    void screenHandoffOpensCard() {
        McpCaller caller = caller(false, null);
        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget("TAB1", null));
        when(requests.handOffScreen(OWNER, 5L, "TAB1", "bot_check", "사람 확인을 풀어 주세요", null, false)).thenReturn(BrowserTabRequests.ScreenHandoff.OPENED);

        Map<String, Object> result = tools.screen(caller, "human_check", "current", "사람 확인을 풀어 주세요", null);

        assertThat(result.get("isError")).isEqualTo(false);
        assertThat(result.toString()).contains("handed_off", "human_check", "다 했어요");
    }


    /** 앞서 보낸 인증 요청이 갔는지 모르는 사이트의 화면이다. */
    private void unconfirmedOnTab(McpCaller caller) {
        when(browser.handoffSite(caller, "TAB1")).thenReturn(Optional.of("example.com"));
        when(simpleAuths.unconfirmedAt(OWNER, "example.com")).thenReturn(Optional.of(Instant.parse("2026-12-25T01:02:03.456Z")));
    }


    @Test
    @DisplayName("앞서 보낸 인증 요청이 갔는지 모르는 사이트의 화면은 막지 않고 넘기되, 보낸 때와 휴대폰을 먼저 확인하라는 말을 결과 글에 함께 준다")
    void screenHandoffTellsUnconfirmedAuth() {
        McpCaller caller = caller(false, null);
        unconfirmedOnTab(caller);
        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget("TAB1", null));
        when(requests.handOffScreen(any(), any(), any(), any(), any(), any(), anyBoolean())).thenReturn(BrowserTabRequests.ScreenHandoff.OPENED);

        assertThat(tools.screen(caller, "user_asked", "current", "인증 요청을 눌러 주세요", null).toString())
            .contains("handed_off", "2026-12-25T10:02:03+09:00", "휴대폰에 인증 요청이 왔는지 먼저 확인");
    }


    @Test
    @DisplayName("다른 사이트의 화면이거나 앞 인증 요청이 정리된 사이트면 결과 글에 휴대폰 확인을 붙이지 않는다")
    void screenHandoffStaysQuietForOthers() {
        McpCaller caller = caller(false, null);
        unconfirmedOnTab(caller);
        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget("TAB1", null));
        when(requests.handOffScreen(any(), any(), any(), any(), any(), any(), anyBoolean())).thenReturn(BrowserTabRequests.ScreenHandoff.OPENED);

        when(browser.handoffSite(caller, "TAB1")).thenReturn(Optional.of("other.com"));
        assertThat(tools.screen(caller, "identity", "current", null, null).toString()).as("다른 사이트").contains("handed_off").doesNotContain("간편인증 요청");
        when(browser.handoffSite(caller, "TAB1")).thenReturn(Optional.of("example.com"));
        when(simpleAuths.unconfirmedAt(OWNER, "example.com")).thenReturn(Optional.empty());
        assertThat(tools.screen(caller, "identity", "current", null, null).toString()).as("정리된 요청").contains("handed_off").doesNotContain("간편인증 요청");
    }


    @Test
    @DisplayName("결제 넘기기의 결과 글에도 휴대폰 확인을 붙이고, 결제 안내는 그대로 남긴다")
    void paymentHandoffKeepsBothNotices() {
        McpCaller caller = caller(false, null);
        unconfirmedOnTab(caller);
        when(browser.paymentTab(caller, "current")).thenReturn(new PaymentTabResult("TAB1", null));
        when(handoffs.open(7L, 5L, "TAB1", PaymentHandoffs.Stage.VERIFY, null)).thenReturn(new PaymentHandoffs.Opened(true, "결제 화면을 넘겼다."));

        assertThat(tools.handoff(caller, "current", PaymentHandoffs.Stage.VERIFY, null).toString())
            .contains("결제 화면을 넘겼다.", "휴대폰에 인증 요청이 왔는지 먼저 확인");
    }


    @Test
    @DisplayName("앱에 넣을 코드가 뜬 화면을 넘기려 하면 화면을 넘기지 않고 로그인 카드와 코드를 준 결과를 그대로 돌려준다")
    void shownCodeBecomesLoginCard() {
        McpCaller caller = caller(false, null);
        Map<String, Object> login = Map.of("isError", false, "content", List.of(Map.of("type", "text", "text", "{\"status\":\"login_required\",\"code\":\"1234567\"}")));
        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget("TAB1", null));
        when(shownCodes.before(caller, "TAB1", null, false)).thenReturn(new ShownCode(Optional.of("1234567"), Optional.of(login)));

        assertThat(tools.screen(caller, "identity", "current", null, null)).isSameAs(login);
        assertThat(tools.screen(caller, "unknown_screen", "current", null, null)).as("막힌 까닭을 적지 않아도 코드를 먼저 준다").isSameAs(login);
        verify(requests, never()).handOffScreen(any(), any(), any(), any(), any(), any(), anyBoolean());
    }


    @Test
    @DisplayName("사용자가 화면을 넘겨 달라고 했거나 로그인 화면이 아니면 화면을 넘기면서 코드도 함께 준다")
    void handoffTellsShownCode() {
        McpCaller caller = caller(false, null);
        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget("TAB1", null));
        when(shownCodes.before(caller, "TAB1", null, true)).thenReturn(new ShownCode(Optional.of("1234567"), Optional.empty()));
        when(requests.handOffScreen(OWNER, 5L, "TAB1", "unexpected_page", null, null, true)).thenReturn(BrowserTabRequests.ScreenHandoff.OPENED);

        assertThat(tools.screen(caller, "user_asked", "current", null, null).toString()).contains("handed_off", "1234567", "답의 첫 줄에 code");
    }


    @Test
    @DisplayName("이미 사람에게 넘긴 탭은 코드를 다시 읽지 않고 열려 있는 카드를 가리킨다")
    void handedOffTabIsNotReadAgain() {
        McpCaller caller = caller(false, null);
        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget("TAB1", null));
        when(requests.handedOff(OWNER, "TAB1")).thenReturn(true);
        when(requests.handOffScreen(OWNER, 5L, "TAB1", "device_check", null, null, false)).thenReturn(BrowserTabRequests.ScreenHandoff.ALREADY_OPEN);

        assertThat(tools.screen(caller, "identity", "current", null, null).toString()).contains("handed_off").doesNotContain("\"code\"");
        verify(shownCodes, never()).before(any(), any(), any(), anyBoolean());
    }


    @Test
    @DisplayName("예상 밖 화면을 넘길 때 막힌 까닭과 사람의 다음 행동이 없으면 넘기지 않는다")
    void unexpectedScreenNeedsGuide() {
        McpCaller caller = caller(false, null);
        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget("TAB1", null));
        assertThat(tools.screen(caller, "unknown_screen", "current", null, null).toString()).contains("message", "무엇이 막혔고");
        assertThat(tools.screen(caller, "no_progress", "current", "", null).toString()).contains("message", "무엇이 막혔고");
        assertThat(tools.screen(caller, "no_progress", "current", "화면을 열어 주세요", null).toString()).contains("reason", "무엇이 막혔고");
        verify(requests, never()).handOffScreen(any(), any(), any(), any(), any(), any(), anyBoolean());
    }


    @Test
    @DisplayName("type 마다 지금 넘기기 종류로 옮긴다: 그림 글자는 captcha, 본인 인증은 device_check, 모르는 화면과 진척 없음과 사용자 요청은 unexpected_page")
    void screenTypesMapToNeeds() {
        assertThat(McpPaymentTools.SCREEN_TYPES).containsEntry("captcha", "captcha").containsEntry("identity", "device_check")
            .containsEntry("unknown_screen", "unexpected_page").containsEntry("no_progress", "unexpected_page").containsEntry("user_asked", "unexpected_page")
            .doesNotContainKey(McpPaymentTools.PAYMENT);
    }


    @Test
    @DisplayName("사람이 지켜보지 않는 실행, 화면을 확인하지 못한 호출, 같은 화면을 이미 두 번 넘긴 호출은 넘기지 않고 거절한다")
    void screenHandoffRefusals() {
        assertThat(tools.screen(caller(true, null), "captcha", "current", null, null).get("isError")).isEqualTo(true);

        McpCaller caller = caller(false, null);
        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget(null, ScreenTarget.Refusal.NO_TAB));
        assertThat(tools.screen(caller, "captcha", "current", null, null).toString()).contains("다시 읽고");

        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget("TAB1", null));
        when(requests.handOffScreen(OWNER, 5L, "TAB1", "captcha", null, null, false)).thenReturn(BrowserTabRequests.ScreenHandoff.LIMIT);
        assertThat(tools.screen(caller, "captcha", "current", null, null).toString()).contains("두 번", "멈췄다");
        assertThat(tools.screen(caller, "captcha", "current", null, null).toString()).as("확인 창에 답할 곳을 알린다").contains("내 브라우저", "직접 할게요");
    }


    @Test
    @DisplayName("주문서나 결제 인증 화면, 열린 결제 넘기기, 다른 일의 브라우저 차례에서는 결제가 아닌 type 으로 넘기지 않고 까닭과 다음 방법을 돌려준다")
    void screenHandoffRespectsPaymentBoundary() {
        McpCaller caller = caller(false, null);
        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget(null, ScreenTarget.Refusal.PAYMENT_SCREEN));
        assertThat(tools.screen(caller, "human_check", "current", null, null).toString()).contains("type 을 payment", "ORDER_SHEET");
        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget(null, ScreenTarget.Refusal.PAYMENT_AUTH));
        assertThat(tools.screen(caller, "identity", "current", null, null).toString()).contains("type 을 payment", "VERIFY");

        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget(null, ScreenTarget.Refusal.PAYMENT_HELD));
        assertThat(tools.screen(caller, "identity", "current", null, null).toString()).contains("결제 화면을 이미 사람에게 넘겼다");
        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget(null, ScreenTarget.Refusal.PAYMENT_DIALOG));
        assertThat(tools.screen(caller, "unknown_screen", "current", null, null).toString()).contains("확인 창", "내 브라우저");
        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget(null, ScreenTarget.Refusal.OTHER_TURN));
        assertThat(tools.screen(caller, "unknown_screen", "current", null, null).toString()).contains("browser_turn_wait");
        verify(requests, never()).handOffScreen(any(), any(), any(), any(), any(), any(), anyBoolean());
    }


    @Test
    @DisplayName("마지막 선택으로 맡긴 구매에서 type payment VERIFY 는 주문서 넘기기 대신 보낸 결제 뒤 인증 넘기기로 받고, 앞 인증 요청이 갔는지 모르면 휴대폰 확인도 알리며, 아니면 까닭을 돌려준다")
    void choiceVerificationHandoff() {
        McpCaller caller = caller(false, null);
        when(browser.usesChoice(caller)).thenReturn(true);
        when(browser.choiceVerification(caller, "current")).thenReturn(new PaymentTabResult("TAB1", null));
        assertThat(tools.handoff(caller, "current", PaymentHandoffs.Stage.VERIFY, null).toString()).contains("결제 인증 화면을 사람에게 넘겼다")
            .doesNotContain("간편인증 요청");
        unconfirmedOnTab(caller);
        assertThat(tools.handoff(caller, "current", PaymentHandoffs.Stage.VERIFY, null).toString()).as("앞 인증 요청이 갔는지 모르는 사이트")
            .contains("결제 인증 화면을 사람에게 넘겼다", "휴대폰에 인증 요청이 왔는지 먼저 확인");
        when(browser.choiceVerification(caller, "current")).thenReturn(new PaymentTabResult(null, "보낸 결제 뒤의 결제 인증 화면이 아니라 넘기지 않았다."));
        assertThat(tools.handoff(caller, "current", PaymentHandoffs.Stage.VERIFY, null).toString()).contains("refused", "넘기지 않았다");
        verify(browser, never()).paymentTab(any(), any());
        verify(handoffs, never()).open(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("넘기기 전에 사람이 가져가 멈춘 답을 받으면 다시 부르라고 하지 않고 그 답을 그대로 돌려주며 카드를 열지 않는다")
    void returnsStoppedAnswerAsIs() {
        McpCaller caller = caller(false, null);
        Map<String, Object> stopped = Map.of("isError", true);
        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget(null, null, stopped));
        when(browser.paymentTab(caller, "current")).thenReturn(new PaymentTabResult(null, null, stopped));
        when(browser.choiceVerification(caller, "current")).thenReturn(new PaymentTabResult(null, null, stopped));

        assertThat(tools.screen(caller, "captcha", "current", null, null)).isSameAs(stopped);
        assertThat(tools.handoff(caller, "current", PaymentHandoffs.Stage.ORDER_SHEET, ORDER)).isSameAs(stopped);
        when(browser.usesChoice(caller)).thenReturn(true);
        assertThat(tools.handoff(caller, "current", PaymentHandoffs.Stage.VERIFY, null)).isSameAs(stopped);

        verify(requests, never()).handOffScreen(any(), any(), any(), any(), any(), any(), anyBoolean());
        verify(handoffs, never()).open(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("브리핑의 웹 서비스 읽기처럼 읽기만 하는 범위에서는 화면을 사람에게 넘기지 않고 그 거절을 돌려준다")
    void screenHandoffRefusesReadOnlyScope() {
        McpCaller caller = caller(false, null);
        Map<String, Object> readOnly = Map.of("isError", true, "content", List.of(Map.of("type", "text", "text", "{\"status\":\"read_only\"}")));
        when(browser.screenHandoffScope(caller)).thenReturn(Optional.of(readOnly));

        assertThat(tools.screen(caller, "identity", "current", null, null)).isSameAs(readOnly);
        verify(browser, never()).screenTarget(any(), any(), anyBoolean());
        verify(requests, never()).handOffScreen(any(), any(), any(), any(), any(), any(), anyBoolean());
    }


    @Test
    @DisplayName("사용자가 넘기라고 한 type 은 사용자 요청 표시를 달아 넘긴다")
    void userAskedIsMarked() {
        McpCaller caller = caller(false, null);
        when(browser.screenTarget(eq(caller), eq("current"), anyBoolean())).thenReturn(new ScreenTarget("TAB1", null));
        when(requests.handOffScreen(OWNER, 5L, "TAB1", "unexpected_page", null, null, true)).thenReturn(BrowserTabRequests.ScreenHandoff.OPENED);
        assertThat(tools.screen(caller, "user_asked", "current", null, null).get("isError")).isEqualTo(false);
        verify(requests).handOffScreen(OWNER, 5L, "TAB1", "unexpected_page", null, null, true);
    }


    @Test
    @DisplayName("넘기기 도구 정의는 이름이 handoff 이고 type 과 tab 이 필수이며, 결제의 긴 규칙은 stage 와 order 칸 설명에만 둔다")
    void handoffDefinition() {
        Map<String, Object> definition = McpPaymentTools.handoffDefinition(false);
        @SuppressWarnings("unchecked")
        Map<String, Object> schema = (Map<String, Object>)definition.get("inputSchema");

        assertThat(definition.get("name")).isEqualTo("browser_handoff");
        assertThat(schema.get("required")).isEqualTo(List.of("type", "tab"));
        assertThat(definition.get("description").toString()).contains("human_check", "user_asked", "browser_login_needed").doesNotContain("ORDER_SHEET");
        assertThat(schema.get("properties").toString()).contains("ORDER_SHEET", "VERIFY");
    }


    /** 화면에 앱에 넣을 코드가 없는 보통 화면이다. */
    @BeforeEach
    void noCodeOnScreen() {
        when(shownCodes.before(any(), any(), any(), anyBoolean())).thenReturn(new ShownCode(Optional.empty(), Optional.empty()));
    }


    private static McpCaller caller(boolean unattended, Long treeRootId) {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(5L);
        when(origin.unattended()).thenReturn(unattended);
        when(origin.treeRootId()).thenReturn(treeRootId);
        return new McpCaller(OWNER, origin, new McpCallContext("root", "session", "call_1"));
    }
}
