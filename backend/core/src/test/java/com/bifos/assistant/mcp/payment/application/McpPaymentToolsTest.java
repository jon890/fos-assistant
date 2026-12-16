package com.bifos.assistant.mcp.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.PaymentTabResult;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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
    private final McpPaymentTools tools = new McpPaymentTools(browser, handoffs, executions);


    @Test
    @DisplayName("결제 넘기기 설명은 신규 접수 전환 뒤에만 맡긴 구매에서 인증 화면만 넘긴다고 안내하고 전환 전에는 주문서 넘기기만 안내한다")
    void handoffDescriptionFollowsIntake() {
        assertThat(McpPaymentTools.handoffDefinition(false).get("description").toString()).contains("ORDER_SHEET").doesNotContain("마지막 선택");
        assertThat(McpPaymentTools.handoffDefinition(true).get("description").toString()).contains("마지막 선택", "purchase 제출", "VERIFY");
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
            + "기존 일을 고쳐 이어 가지 말고 agent_delegate_steps 로 새 구매 계획 카드를 만든다. 마지막 상품 선택 방식이 꺼져 있으면 사람이 카드의 이대로 시작을 누른 뒤 주문 준비를 진행한다.";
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


    private static McpCaller caller(boolean unattended, Long treeRootId) {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(5L);
        when(origin.unattended()).thenReturn(unattended);
        when(origin.treeRootId()).thenReturn(treeRootId);
        return new McpCaller(OWNER, origin, new McpCallContext("root", "session", "call_1"));
    }
}
