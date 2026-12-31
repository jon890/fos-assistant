package com.bifos.assistant.orchestration.subtask.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.orchestration.subtask.application.port.PurchaseComparisonReceipts;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WorkViewsComparisonTest {

    @Test
    @DisplayName("비교 카드 기록은 같은 하위 작업으로 port 에서 읽어 결과를 그대로 돌려준다")
    void delegatesReceiptLookupWithoutInventingFacts() {
        PurchaseComparisonReceipts receipts = mock();
        var row = mock(DelegatedSubtask.class);
        var views = new WorkViews(mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock(),
            receipts, mock(), mock(), Clock.systemUTC());
        when(receipts.of(row)).thenReturn(Optional.of("후보 카드 기록"), Optional.empty());

        assertThat(views.comparisonFacts(row)).contains("후보 카드 기록");
        assertThat(views.comparisonFacts(row)).isEmpty();
        verify(receipts, times(2)).of(row);
    }
}
