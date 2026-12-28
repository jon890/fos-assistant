package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.financial.domain.ConnectorExecutionSnapshot;
import com.bifos.assistant.connector.financial.application.FinancialDigest;
import com.bifos.assistant.connector.payment.domain.PaymentApproval;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentKind;
import com.bifos.assistant.connector.payment.domain.PaymentSheet;
import com.bifos.assistant.crypto.domain.TextCipher;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 결제 묶음의 승인값을 모은다. 승인값은 새로 복사하지 않고 승인 줄마다 봉인한 결제 증거에서 읽는다(설계 DECISION2). 사람이 승인한 줄만 증거가 있다. 대화가
 * 정리되어 증거가 없거나 열지 못한 줄은 빠진다.
 */
@Component
@RequiredArgsConstructor
public class PaymentApprovals {

    private final ConnectorActionRepository actions;
    private final ConnectorActionExecutionRepository contents;
    private final TextCipher cipher;
    private final FinancialDigest digest;


    List<PaymentApproval> of(Long rootId) {
        return actions.findByPaymentRootIdOrderByIdAsc(rootId).stream().flatMap(row -> approval(row).stream()).toList();
    }


    /** 그 승인 줄 하나의 승인값이다. 열지 못하면 빈 값이다. */
    Optional<PaymentApproval> ofAction(Long actionId) {
        return actions.findById(actionId).flatMap(this::approval);
    }


    private Optional<PaymentApproval> approval(ConnectorAction row) {
        return contents.findById(row.id()).flatMap(content -> {
            try {
                return ConnectorExecutionSnapshot.open(row, content, cipher, digest).payment()
                    .map(evidence -> new PaymentApproval(evidence.product(), evidence.options(), evidence.quantity(), evidence.chargeKrw(),
                        evidence.orderTotalKrw()));
            } catch (RuntimeException ex) {
                return Optional.empty();
            }
        });
    }


    /** 화면 판단에 함께 줄 이 결제의 값이다. 인증 묶음은 마지막 승인값, 주문서 묶음은 지금 요약이다. */
    public Map<String, Object> orderOf(PaymentFlow flow, Long rootId) {
        Map<String, Object> order = new LinkedHashMap<>();
        if (flow.kind() == PaymentKind.AUTH) {
            List<PaymentApproval> all = of(rootId);
            if (!all.isEmpty()) {
                PaymentApproval last = all.getLast();
                order.put("product", last.product());
                order.put("options", last.options());
                order.put("quantity", last.quantity());
                order.put("chargeKrw", last.chargeKrw());
                order.put("orderTotalKrw", last.orderTotalKrw());
            }
            return order;
        }
        PaymentSheet sheet = flow.sheet();
        if (sheet != null) {
            order.put("product", sheet.product());
            order.put("options", sheet.options());
            order.put("quantity", sheet.quantity());
            order.put("amountKrw", sheet.amountKrw());
        }
        return order;
    }
}
