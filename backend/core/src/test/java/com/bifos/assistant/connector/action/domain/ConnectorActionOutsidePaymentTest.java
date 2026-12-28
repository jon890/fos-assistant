package com.bifos.assistant.connector.action.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 사람에게 넘긴 카드가 결제 화면이 아닌 것을 서버가 확인한 카드인지 저장한 값으로 가리는지 본다. */
class ConnectorActionOutsidePaymentTest {
    private static final Instant NOW = Instant.parse("2026-12-28T00:00:00Z");


    @Test
    @DisplayName("비서의 도구가 화면을 읽고 띄운 카드만 결제 화면이 아닌 것으로 본다")
    void cardFromAssistantTool() {
        assertThat(card(ControlPlaneActions.CONNECTOR_ID, ActionDecision.ALLOWED).handedOutsidePayment()).isTrue();
    }


    @Test
    @DisplayName("결제 묶음에 든 주문서 카드는 이미 결제했을 수 있는 것으로 본다")
    void cardInPayment() {
        ConnectorAction order = card(ControlPlaneActions.CONNECTOR_ID, ActionDecision.ALLOWED);
        order.joinPayment(7L);

        assertThat(order.handedOutsidePayment()).isFalse();
    }


    @Test
    @DisplayName("플러그인이 알린 카드와 승인한 조작이 멈춘 카드는 결제 화면이었는지 몰라 이미 결제했을 수 있는 것으로 본다")
    void cardWithoutScreenRead() {
        ConnectorAction approved = card(ControlPlaneActions.CONNECTOR_ID, ActionDecision.NEEDS_APPROVAL);
        approved.awaitApproval(NOW.plusSeconds(60));

        assertThat(card("example-shop", ActionDecision.ALLOWED).handedOutsidePayment()).isFalse();
        assertThat(approved.handedOutsidePayment()).isFalse();
    }


    private static ConnectorAction card(String connectorId, ActionDecision decision) {
        boolean allowed = decision == ActionDecision.ALLOWED;
        return ConnectorAction.decided(3L, connectorId, 1L, mock(AgentExecution.class), "mcp__example__act", "browser_page_act",
            new ToolPolicyDecision(decision, null, ToolRisk.WRITE, allowed ? ToolApproval.NONE : ToolApproval.ALWAYS), allowed, "key", "hash", NOW);
    }
}
