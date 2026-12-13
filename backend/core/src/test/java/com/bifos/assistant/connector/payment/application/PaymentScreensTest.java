package com.bifos.assistant.connector.payment.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement.Screen;
import com.bifos.assistant.connector.payment.domain.PaymentApproval;
import com.bifos.assistant.connector.payment.domain.PaymentSheet;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentScreensTest {

    private static final List<PaymentApproval> APPROVALS = List.of(new PaymentApproval("무선 이어폰", List.of("흰색"), 1, 89000L, 92000L));
    private static final PaymentSheet SHEET = new PaymentSheet("가게", "무선 이어폰", List.of(), 1, 89000L);


    @Test
    @DisplayName("판단 답의 JSON 앞뒤에 글이 붙어도 화면 상태와 보이는 값을 읽는다")
    void parsesAnswerWithSurroundingText() {
        PaymentJudgement judgement = PaymentScreens.parse("답: {\"screen\": \"COMPLETED\", \"productMatches\": true, \"paidKrw\": 89000, \"quantity\": 1} 끝");

        assertThat(judgement).isEqualTo(new PaymentJudgement(Screen.COMPLETED, true, 89000L, 1));
    }


    @Test
    @DisplayName("모르는 화면 상태나 JSON 이 아닌 답은 읽지 못함으로 본다")
    void unknownScreenIsUnreadable() {
        assertThat(PaymentScreens.parse("{\"screen\": \"DONE\"}").screen()).isEqualTo(Screen.UNREADABLE);
        assertThat(PaymentScreens.parse("완료 화면이에요").screen()).isEqualTo(Screen.UNREADABLE);
    }


    @Test
    @DisplayName("인증 넘기기는 상품이 같고 결제 금액이 청구액이나 주문 금액과 같을 때만 완료로 받는다")
    void authenticationCompletionMatchesApproval() {
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, 89000L, null), APPROVALS)).isTrue();
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, 92000L, 1), APPROVALS)).isTrue();
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, 50000L, 1), APPROVALS)).isFalse();
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, false, 89000L, 1), APPROVALS)).isFalse();
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, 89000L, 2), APPROVALS)).isFalse();
    }


    @Test
    @DisplayName("모델이 완료라고 해도 결제 금액이 보이지 않으면 완료로 받지 않는다")
    void completionWithoutAmountIsRejected() {
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, null, 1), APPROVALS)).isFalse();
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, null, 1), SHEET)).isFalse();
    }


    @Test
    @DisplayName("주문서 넘기기는 요약의 금액과 같아야 하고, 요약에 금액이 없거나 요약이 없으면 완료로 받지 않는다")
    void orderSheetCompletionNeedsSheetAmount() {
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, 89000L, 1), SHEET)).isTrue();
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, 90000L, 1), SHEET)).isFalse();
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, 89000L, 1),
            new PaymentSheet("가게", "무선 이어폰", List.of(), 1, null))).isFalse();
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, 89000L, 1), (PaymentSheet)null)).isFalse();
    }


    @Test
    @DisplayName("완료가 아닌 화면은 값이 맞아도 완료로 받지 않는다")
    void activeScreenIsNotCompletion() {
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.ACTIVE, true, 89000L, 1), APPROVALS)).isFalse();
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.EXPIRED, true, 89000L, 1), SHEET)).isFalse();
    }
}
