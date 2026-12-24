package com.bifos.assistant.connector.approval.domain;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import java.util.EnumSet;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 결제 묶음이 맡는 넘기기를 가리는 규칙이다. 카드의 마침 단추와 묶음의 상태 전이가 같은 줄을 고르도록 함께 읽는다. 결제의 안전 규칙이라 종류의 표
 * ({@link HandoffNeed})가 아니라 결제 쪽에 둔다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PaymentBundleHandoffs {

    private static final Set<HandoffNeed> STEPS = EnumSet.of(HandoffNeed.PAYMENT, HandoffNeed.PAYMENT_AUTH, HandoffNeed.HUMAN_STEP);


    /** 결제를 마치는 단계의 넘기기인가. 묶음에 들었는지와 닫혔는지는 보지 않는다. */
    public static boolean paymentStep(ConnectorAction action) {
        return action.handoff() != null && action.handoff().need() != null && STEPS.contains(action.handoff().need());
    }


    /**
     * 마침 단추를 결제 묶음이 처리하는 넘기기인가. 승인 줄의 「직접 마치세요」 넘기기는 묶음에 든 줄이어도 묶음 없는 넘기기로 닫는다(결제 넘기기 설계 「새 승인 카드를
     * 묶음에 붙이는 길」).
     */
    public static boolean closedByBundle(ConnectorAction action) {
        return action.paymentRootId() != null && paymentStep(action)
            && !(action.handoff().need() == HandoffNeed.PAYMENT && action.productOfferId() != null);
    }
}
