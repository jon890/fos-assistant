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
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ConnectorRoomCardsTest {

    @ParameterizedTest(name = "{0} 이면 {1}")
    @CsvSource({"HANDED, true", "LOOKUP, true", "DEFERRED, true", "DONE, false", "STOPPED, false"})
    @DisplayName("사람이 결제하는 중이거나 내역을 확인하는 중이거나 할 일로 내린 결제는 열린 카드로 보고, 끝난 결제는 보지 않는다")
    void unfinishedPaymentsAreOpen(PaymentPhase phase, boolean open) {
        PaymentFlow flow = mock(PaymentFlow.class);
        when(flow.phase()).thenReturn(phase);
        PaymentFlows flows = mock(PaymentFlows.class);
        when(flows.roots(1L, 2L)).thenReturn(List.of(new PaymentRoot(mock(ConnectorAction.class), flow)));

        ConnectorRoomCards cards = new ConnectorRoomCards(mock(ConnectorHandoffRepository.class), mock(ConnectorActionRepository.class), flows);

        assertThat(cards.anyOpen(1L, 2L)).isEqualTo(open);
    }
}
