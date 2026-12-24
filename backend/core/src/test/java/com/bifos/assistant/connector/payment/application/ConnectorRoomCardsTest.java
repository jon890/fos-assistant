package com.bifos.assistant.connector.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentRoot;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ConnectorRoomCardsTest {

    private static final Instant SESSION_START = Instant.parse("2026-11-11T01:00:00Z");


    @ParameterizedTest(name = "{0} 이고 session 시작 {1}초 뒤에 만들었으면 {2}")
    @CsvSource({"HANDED, 0, true", "LOOKUP, 60, true", "DEFERRED, 60, true", "DONE, 60, false", "STOPPED, 60, false", "HANDED, -1, false",
        "DEFERRED, -1, false"})
    @DisplayName("사람이 결제하는 중이거나 내역을 확인하는 중이거나 할 일로 내린 결제는 열린 카드로 보고, 끝난 결제와 지난 session 의 결제는 보지 않는다")
    void unfinishedPaymentsAreOpen(PaymentPhase phase, long afterStart, boolean open) {
        PaymentFlow flow = mock(PaymentFlow.class);
        when(flow.phase()).thenReturn(phase);
        ConnectorAction first = mock(ConnectorAction.class);
        when(first.createdAt()).thenReturn(SESSION_START.plusSeconds(afterStart));
        PaymentFlows flows = mock(PaymentFlows.class);
        when(flows.roots(1L, 2L)).thenReturn(List.of(new PaymentRoot(first, flow)));

        ConnectorRoomCards cards = new ConnectorRoomCards(mock(ConnectorHandoffRepository.class), mock(ConnectorActionRepository.class), flows);

        assertThat(cards.anyOpen(1L, 2L, SESSION_START)).isEqualTo(open);
    }
}
