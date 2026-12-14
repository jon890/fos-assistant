package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentRoot;
import com.bifos.assistant.mcp.payment.application.port.PaymentPopupGrant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결제 뒤 정리 중인 묶음의 넘긴 탭에서 팝업 거절 단추 하나만 카드 없이 받는다(docs/features/connectors/payment-handoff/design.md 의 「확정 단추(REQ5)와
 * 팝업(REQ6)」, DECISION19). 비서가 고른 조작이 클릭 하나이고, 사람 몫 요소가 아니며, 판단 호출이 고른 거절 단추와 같을 때만 허락한다. 한 정리에서 3번까지다.
 * 가입, 구독, 동의 단추를 가리는 것은 코드의 글자 규칙이 아니라 두 모델의 판단이다(스펙 DECISION24).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentPopupGrants implements PaymentPopupGrant {
    private final PaymentFlows flows;
    private final PaymentScreens screens;
    private final PlatformTransactionManager transactionManager;


    /** 정리 중인 묶음과 그 넘긴 탭의 넘기기 줄이다. */
    private record Handed(PaymentRoot root, ConnectorAction row) {
    }


    @Override
    public Decision decide(Long userId, Long conversationId, String tabId, PageRead read, List<PageStep> steps) {
        if (tabId == null) {
            return Decision.NONE;
        }
        Optional<Handed> handed = Optional.ofNullable(new TransactionTemplate(transactionManager).execute(status -> flows.roots(userId, conversationId).stream()
            .filter(found -> found.flow().phase() == PaymentPhase.WRAPPING)
            .flatMap(found -> flows.handedRow(found.first().id(), found.flow()).filter(row -> tabId.equals(row.handoff().tab()))
                .map(row -> new Handed(found, row)).stream())
            .findFirst()
            .orElse(null)));
        if (handed.isEmpty()) {
            return Decision.NONE;
        }
        Long rootId = handed.get().root().first().id();
        if (steps.size() != 1 || steps.getFirst().action() != PageStep.Action.CLICK) {
            log.info("팝업 정리 거절 rootId={} why=steps", rootId);
            return Decision.REFUSE;
        }
        String ref = steps.getFirst().ref();
        boolean button = read.element(ref).filter(element -> "button".equals(element.get("kind"))
            && !Boolean.TRUE.equals(element.get("human_only")) && !Boolean.TRUE.equals(element.get("disabled"))
            && !Boolean.TRUE.equals(element.get("toggle"))).isPresent();
        if (!button || handed.get().root().flow().wrapClicks() >= PaymentFlows.MAX_WRAP_CLICKS) {
            log.info("팝업 정리 거절 rootId={} why={}", rootId, button ? "limit" : "not_dismissible");
            return Decision.REFUSE;
        }
        Optional<String> decline = screens.declineTarget(userId, handed.get().row().originExecutionId(), read);
        if (decline.isEmpty() || !decline.get().equals(ref)) {
            log.info("팝업 정리 거절 rootId={} why=judge", rootId);
            return Decision.REFUSE;
        }
        boolean counted = Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status -> flows.popupClicked(userId, rootId)));
        return counted ? Decision.ALLOW : Decision.REFUSE;
    }
}
