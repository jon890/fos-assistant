package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.OwnCasesOnly;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/** 비서가 대화에서 직접 하던 결제를 할 일로 내린 뒤의 "지금 하기" 를 본다. 준비 코드는 {@link PaymentReopenTest} 의 것을 쓴다. */
@ExtendWith(OwnCasesOnly.class)
class DirectPaymentTodoTest extends PaymentReopenTest {

    @Test
    @DisplayName("같은 대화에서 다른 결제 화면이 열려 있으면 지금 하기 대신 까닭을 보이고 늦게 누른 요청도 거절하며, 그 화면이 끝나면 지금 하기가 다시 보여 누를 때 내역 확인을 시작한다")
    void waitsWhileOtherPaymentScreenIsOpen() {
        browserRunning();
        ConnectorAction sheet = openSheet("TAB7", 18900L);
        reminders.remind(clock.instant().plus(Duration.ofMinutes(30)));
        assertThat(flowOf(sheet).phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(todo().paymentResumable()).as("다른 화면이 없음").isTrue();

        clock.set(clock.instant().plusSeconds(1));
        assertThat(handAgain("TAB8", true)).as("다른 상품이라고 밝힘").isTrue();

        assertThat(todo().paymentResumable()).as("다른 화면이 열림").isFalse();
        assertThat(todo().paymentWorkWaiting()).isTrue();
        assertThatThrownBy(() -> todos.resume(user.id(), todo().publicId())).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PAYMENT_WORK_WAITING));
        assertThat(flowOf(sheet).phase()).as("거절해도 할 일은 그대로다").isEqualTo(PaymentPhase.DEFERRED);

        stop(handoffOn("TAB8"));

        assertThat(todo().paymentResumable()).as("그 화면이 끝남").isTrue();
        todos.resume(user.id(), todo().publicId());
        assertThat(flowOf(sheet).phase()).isEqualTo(PaymentPhase.LOOKUP);
    }


    private FollowUpSnapshot todo() {
        return followUps.list(user).stream().filter(row -> row.title().contains("결제 마치기")).findFirst().orElseThrow();
    }
}
