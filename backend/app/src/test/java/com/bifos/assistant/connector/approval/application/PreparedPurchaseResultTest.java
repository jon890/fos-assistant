package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.shared.contract.common.ChoiceIntent;
import com.bifos.assistant.testsupport.OwnCasesOnly;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/** 주문서 준비만 맡긴 일에서 사용자가 직접 결제했을 때 결과를 전하는 비서가 무엇을 받는지 본다. 준비 코드는 {@link ChoiceSubmissionTest} 의 것을 쓴다. */
@ExtendWith(OwnCasesOnly.class)
class PreparedPurchaseResultTest extends ChoiceSubmissionTest {

    @Test
    @DisplayName("준비만 맡긴 주문서를 넘겨받아 사용자가 직접 결제하고 내역에서 그 주문을 찾으면, 결과에 사람이 낸 결제라고 남긴다")
    void paidOnHandedSheetIsTold() {
        prepared();
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.UNREADABLE)).when(screens).judge(any(), any(), any(), any(), any());
        openSheet(caller, "tab", "컵", false);
        flows.finished(handoff(), true);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);

        foundOrder(seen("컵", 18900L));

        assertThat(paymentFact()).contains("결제 완료로 닫았다", "사람이 넘겨받은 화면에서 낸 결제", "18,900원").doesNotContain("비서가 제출한 결제다");
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("준비만 맡긴 일에서 결제가 아닌 화면을 넘겨받은 사용자가 거기서 주문했으면, 서버는 결제를 확인한 적이 없어 결과에 결제 사실을 적지 않는다")
    void orderedOnPlainScreenHasNoFact() {
        prepared();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);

        assertThat(waits.paymentFacts(subtaskId, null)).isEmpty();
        assertThat(clicks).hasValue(0);
    }


    private void prepared() {
        jdbc.update("delete from product_offer where user_id = ?", user.id());
        caller = withChoice("PREPARE");
        id = null;
        id = openChoice(caller);
        assertThat(candidates.report(caller, preview(id, 1))).contains("조건을 카드에");
        offers.commitChoice(user, id, 3, new LastChoice.Selection("cup", List.of(), 1, 0, null), ChoiceIntent.PREPARE);
    }
}
