package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.action.application.port.PaymentWrappingTabs;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 그 범위에서 결제 뒤 정리({@code WRAPPING}) 중인 묶음의 넘긴 탭을 읽는다. 잠그지 않는다. */
@Component
@RequiredArgsConstructor
public class PaymentWrappingTabsReader implements PaymentWrappingTabs {
    private final PaymentFlows flows;


    @Override
    @Transactional(readOnly = true)
    public Set<String> wrappingTabs(long userId, Long conversationId, Long subtaskId) {
        if (conversationId == null && subtaskId == null) {
            return Set.of();
        }
        PaymentFlow.Scope scope = new PaymentFlow.Scope(subtaskId, conversationId);
        return flows.roots(userId, conversationId).stream()
            .filter(found -> found.flow().phase() == PaymentPhase.WRAPPING && found.flow().scope().equals(scope))
            .flatMap(found -> flows.handedRow(found.first().id(), found.flow()).stream())
            .map(row -> row.handoff().tab())
            .collect(Collectors.toSet());
    }
}
