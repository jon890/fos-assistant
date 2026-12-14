package com.bifos.assistant.connector.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionExecution;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorFinancialSummaries;
import com.bifos.assistant.connector.approval.application.dto.PaymentHandoffResult;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionCurrent;
import com.bifos.assistant.connector.financial.application.PurchaseOrigins;
import com.bifos.assistant.connector.financial.application.dto.ConnectorExecutionReadContext;
import com.bifos.assistant.connector.offer.application.CheckoutDrafts;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.connector.payment.application.port.RetiringOrderChecker.Result;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.shared.auth.UserAccessPolicy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class RetiringOrderChecksTest {
    private static final String ID = "naver-shopping";
    private final HermesConnectorClient hermes = mock(HermesConnectorClient.class);


    private ConnectorManifest catalog() {
        var tool = new ConnectorTool("check_shopping_order", "READ", "none", "주문 확인", false, List.of(), "", Map.of(), null, null, null, false, true);
        return new ConnectorManifest(ID, "쇼핑", "", List.of(), tool.name(), ID, 2, List.of(tool));
    }


    @Test
    @DisplayName("이전 목록을 다시 받아도 쇼핑 담당을 만들거나 재연결할 수 없고 다른 연결은 보인다")
    void hideRetiredManifest() {
        var other = new ConnectorManifest("other", "다른 담당", "", List.of(), null, "other", 3, List.of());
        when(hermes.readCatalog()).thenReturn(List.of(catalog(), other));
        assertThat(ConnectorManifests.find(hermes, ID)).isEmpty();
        assertThat(ConnectorManifests.read(hermes)).containsExactly(other);
    }


    @Test
    @DisplayName("사람에게 넘긴 뒤 같은 금액이 실제 결제된 내역만 인정하고 이전 응답이나 결제 전 주문은 보류한다")
    void confirmPaidOrderOnly() {
        var contents = mock(ConnectorActionExecutionRepository.class);
        var current = mock(ConnectorExecutionCurrent.class);
        var summaries = mock(ConnectorFinancialSummaries.class);
        var origins = mock(PurchaseOrigins.class);
        var access = mock(UserAccessPolicy.class);
        var turns = mock(BrowserTurns.class);
        var seats = mock(BrowserTurnSeats.class);
        var checks = new RetiringOrderChecks(contents, current, summaries, mock(PaymentApprovals.class), mock(ProductOfferRepository.class),
            mock(CheckoutDrafts.class), hermes, origins, access, turns, seats, mock(TransactionTemplate.class));
        var action = mock(ConnectorAction.class);
        var id = UUID.randomUUID();
        when(action.publicId()).thenReturn(id);
        when(action.id()).thenReturn(1L);
        when(action.userId()).thenReturn(2L);
        when(action.conversationId()).thenReturn(3L);
        when(action.originExecutionId()).thenReturn(4L);
        when(action.connectorId()).thenReturn(ID);
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.PAYMENT, "TAB1", Instant.parse("2026-01-01T00:00:00Z")));
        when(action.resultText()).thenReturn(new PaymentHandoffResult(12000, 12000).toStored());
        when(access.allowed(2L)).thenReturn(true);
        when(origins.allows(2L, 4L, 3L)).thenReturn(true);
        when(turns.request(eq(2L), anyString(), eq(3L), eq(false))).thenReturn(BrowserTurnAnswer.GRANTED);
        when(contents.findById(1L)).thenReturn(Optional.of(mock(ConnectorActionExecution.class)));
        var context = mock(ConnectorExecutionReadContext.class);
        when(context.profile()).thenReturn("owner");
        when(context.mcpServer()).thenReturn(ID);
        when(current.readContext(id)).thenReturn(context);
        when(summaries.checkoutUrlOf(action)).thenReturn(Optional.of("https://example.org/product"));
        when(hermes.readCatalog()).thenReturn(List.of(catalog()));
        var reply = JsonMapper.builder().build().createObjectNode().put("status", "CONFIRMED");
        var order = reply.putObject("order").put("ordered_at", "2026-01-01T00:00:01Z").put("paid_amount_krw", 12000);
        when(hermes.execute(eq("owner"), eq(ID), eq(HermesToolName.of(ID, "check_shopping_order")), anyString())).thenReturn(CallResult.success(reply));
        assertThat(checks.check(action)).isEqualTo(Result.UNCONFIRMED);
        reply.put("paid", false);
        assertThat(checks.check(action)).isEqualTo(Result.UNCONFIRMED);
        reply.put("paid", true);
        assertThat(checks.check(action)).isEqualTo(Result.CONFIRMED);
        order.put("paid_amount_krw", 10000);
        assertThat(checks.check(action)).isEqualTo(Result.UNCONFIRMED);
        order.put("paid_amount_krw", 12000).put("ordered_at", "2025-12-31T23:59:59Z");
        assertThat(checks.check(action)).isEqualTo(Result.UNCONFIRMED);
        order.put("ordered_at", "2026-01-01T00:00:01Z");
        when(turns.request(eq(2L), anyString(), eq(3L), eq(false)))
            .thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0));
        assertThat(checks.check(action)).isEqualTo(Result.DEFERRED);
        verify(seats, times(6)).releaseLookup(eq(2L), anyString());
    }
}
