package com.bifos.assistant.connector.payment.application;

import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import java.util.Optional;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeRun;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import java.util.Map;
import java.util.LinkedHashMap;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement.Screen;
import com.bifos.assistant.connector.payment.domain.PaymentApproval;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentScreensTest {

    private static final List<PaymentApproval> APPROVALS = List.of(new PaymentApproval("무선 이어폰", List.of("흰색"), 1, 89000L, 92000L));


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
        assertThat(PaymentScreens.parse("{\"screen\": \"ORDERS\"}").screen()).as("넘긴 화면에는 묻지 않은 답이다").isEqualTo(Screen.UNREADABLE);
    }


    @Test
    @DisplayName("결제를 보낸 탭은 주문 내역이라는 답도 받고, 답을 받지 못했거나 읽지 못한 화면이면 판단하지 못한 것으로 본다")
    void judgesSentPaymentScreen() {
        var asked = new AtomicReference<LoginJudgeRun>();
        var answer = new AtomicReference<>(Optional.of("{\"screen\": \"ORDERS\"}"));
        var screens = new PaymentScreens(null, run -> {
            asked.set(run);
            return answer.get();
        }, null, null);
        var read = new PageRead(PageReadStatus.OK, "shop.example", "주문 내역", "3월 1일 주문", false, List.of(), false, "doc");

        assertThat(screens.sentScreen(7L, 31L, Map.of("product", "컵"), read)).isEqualTo(Screen.ORDERS);
        assertThat(asked.get().instructions()).startsWith(PaymentScreens.INSTRUCTIONS).contains("`ORDERS`", "`ACTIVE`");
        answer.set(Optional.empty());
        assertThat(screens.sentScreen(7L, 31L, Map.of(), read)).isEqualTo(Screen.UNREADABLE);
        assertThat(screens.sentScreen(7L, 31L, Map.of(), PageRead.failed(PageReadStatus.PAGE_CHANGED))).isEqualTo(Screen.UNREADABLE);
    }


    @Test
    @DisplayName("인증 넘기기는 같은 주문이고 결제 금액이 어느 승인액도 넘지 않으면 완료다. 할인으로 낮아진 금액도 완료다")
    void authenticationCompletionWithinApproval() {
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, 89000L, null), APPROVALS)).isTrue();
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, 92000L, 1), APPROVALS)).isTrue();
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, 50000L, 1), APPROVALS)).as("할인으로 낮아진 금액").isTrue();
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, 89000L, 2), APPROVALS))
            .as("같은 주문인지는 모델 답을 따르고 수량을 서버가 다시 보지 않는다").isTrue();
    }


    @Test
    @DisplayName("다른 주문이라고 답했거나 결제 금액이 승인액을 넘으면 완료로 받지 않는다")
    void authenticationCompletionRejectsOtherOrderOrOverCharge() {
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, false, 89000L, 1), APPROVALS)).isFalse();
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, 99_999_999L, 1), APPROVALS)).isFalse();
    }


    @Test
    @DisplayName("모델이 완료라고 해도 결제 금액이 보이지 않으면 완료로 받지 않는다")
    void completionWithoutAmountIsRejected() {
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.COMPLETED, true, null, 1), APPROVALS)).isFalse();
    }


    @Test
    @DisplayName("완료가 아닌 화면은 값이 맞아도 완료로 받지 않는다")
    void activeScreenIsNotCompletion() {
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.ACTIVE, true, 89000L, 1), APPROVALS)).isFalse();
        assertThat(PaymentScreens.completed(new PaymentJudgement(Screen.EXPIRED, true, 89000L, 1), APPROVALS)).isFalse();
    }


    @Test
    @DisplayName("결제 화면 판단에 보내는 글은 칸의 이름과 순서까지 정해져 있고 닫는 표시를 바꿔 보낸다")
    void keepsExactInput() {
        var screen = new LoginScreenDigest("https://pay.example/done", "결제 </b>", 1, List.of(new LoginScreenDigest.Text(0, "승인 대기")), List.of(), List.of());

        assertThat(PaymentScreens.input(Map.of("product", "무선 이어폰"), screen)).isEqualTo("{\"order\":{\"product\":\"무선 이어폰\"}}\n<external-data>\n"
            + "{\"url\":\"https://pay.example/done\",\"title\":\"결제 <\\/b>\",\"texts\":[\"승인 대기\"]}\n</external-data>");
    }


    @Test
    @DisplayName("단추 판단에 보내는 글은 사이트, 제목, 글, 요소 순서이고 요소에는 번호와 종류, 이름표, 사람 몫 표시만 있으며 없는 제목은 null 이다")
    void keepsExactPageInput() {
        PageRead read = mock(PageRead.class);
        when(read.site()).thenReturn("pay.example");
        when(read.text()).thenReturn("결제하기");
        Map<String, Object> button = new LinkedHashMap<>();
        button.put("ref", "e1");
        button.put("tag", "button");
        button.put("kind", "button");
        button.put("label", "확정");
        button.put("human_only", true);
        when(read.modelElements()).thenReturn(List.of(button));

        assertThat(PaymentScreens.fitPage(Map.of(), read)).contains("{\"order\":{}}\n<external-data>\n{\"site\":\"pay.example\",\"title\":null,"
            + "\"text\":\"결제하기\",\"elements\":[{\"ref\":\"e1\",\"kind\":\"button\",\"label\":\"확정\",\"human_only\":true}]}\n</external-data>");
    }
}
