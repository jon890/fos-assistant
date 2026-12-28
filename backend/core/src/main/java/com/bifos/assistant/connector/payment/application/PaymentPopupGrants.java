package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.domain.PageAddress;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.offer.application.LastChoiceOffers;
import com.bifos.assistant.connector.payment.application.support.PaymentLeftScreens;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentKind;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentRoot;
import com.bifos.assistant.mcp.payment.application.port.PaymentPopupGrant;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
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
    private final LastChoiceOffers choices;
    private final PlatformTransactionManager transactionManager;
    private final PaymentLeftScreens left;


    /** 정리 중인 묶음과 그 넘긴 탭의 넘기기 줄이다. */
    private record Handed(PaymentRoot root, ConnectorAction row) {
    }


    /**
     * 돌려받은 뒤 다른 일이 다시 쓰는 탭인가. 넘긴 화면을 돌려받은 뒤(화면 판단을 기다리는 동안도 포함한다) 사람이 승인한 구매가 맡았거나, 비서가 그 탭에 다른 주소를 열어 넘긴
     * 화면을 떠났고 사용자의 다른 요청에서 온 조작이면 그렇다. 질문 번호만 다르면 같은 구매의 다음 말("팝업을 닫아 줘")일 수 있어 아니라고 본다. 돌려받기 전에 받은 승인은 사람이
     * 넘긴 화면에서 이미 결제했을 수 있어 아니라고 본다. 제출한 결제의 인증을 넘겼던 화면도 아니라고 본다.
     */
    private boolean reused(PaymentRoot root, ConnectorAction row, AgentExecution caller, String tabId) {
        return root.flow().kind() == PaymentKind.ORDER_SHEET && !flows.verification(row)
            && (choices.approvedSince(caller, tabId, row.handoff().closedAt()) || left.left(row.id()) && flows.otherRequest(row, caller));
    }


    @Override
    public boolean guarding(AgentExecution caller) {
        return !returned(caller).isEmpty() || !checked(caller).isEmpty();
    }


    @Override
    public void opened(AgentExecution caller, String tabId, String before, String requested, String arrived) {
        if (arrived == null || arrived.isBlank()) {
            return;
        }
        returned(caller).stream().filter(row -> tabId.equals(row.handoff().tab()))
            .forEach(row -> left.opened(row.id(), before, requested, arrived, false));
        checked(caller).stream().filter(found -> tabId.equals(found.row().handoff().tab()))
            .forEach(found -> left.opened(found.row().id(), before, requested, arrived, found.root().flow().phase() != PaymentPhase.LOOKUP));
    }


    /** 이 대화에서 돌려받아 판단하거나 정리하는 주문서의 넘기기 줄이다. */
    private List<ConnectorAction> returned(AgentExecution caller) {
        return new TransactionTemplate(transactionManager).execute(status -> flows.roots(caller.userId(), caller.conversationId()).stream()
            .filter(found -> found.flow().kind() == PaymentKind.ORDER_SHEET)
            .filter(found -> found.flow().phase() == PaymentPhase.CHECKING || found.flow().phase() == PaymentPhase.WRAPPING)
            .flatMap(found -> flows.handedRow(found.first().id(), found.flow()).stream())
            .filter(row -> row.handoff().closedAt() != null).toList());
    }


    /** 만료를 확인한 뒤 비서가 이 일에서 내역을 읽거나 주문서를 다시 준비하는 묶음과, 아직 열려 있는 넘기기 줄이다. */
    private List<Handed> checked(AgentExecution caller) {
        return new TransactionTemplate(transactionManager).execute(status -> flows
            .assistantHandoffs(caller.userId(), new PaymentFlow.Scope(caller.subtaskId(), caller.conversationId())).entrySet().stream()
            .map(found -> new Handed(found.getKey(), found.getValue())).toList());
    }


    /** 문서 안의 위치({@code #})와 끝의 {@code /} 만 다르면 같은 주소다. */
    private static boolean samePage(String left, String right) {
        return right != null && PageAddress.of(left).equals(PageAddress.of(right));
    }


    @Override
    public boolean wrapping(AgentExecution caller, String tabId) {
        return handed(caller, tabId).isPresent();
    }


    /** 이 대화에서 정리 중인 묶음 가운데 그 탭을 넘긴 것이다. 다른 일이 다시 쓰는 탭이면 비어 있다. */
    private Optional<Handed> handed(AgentExecution caller, String tabId) {
        return Optional.ofNullable(new TransactionTemplate(transactionManager).execute(status -> flows.roots(caller.userId(), caller.conversationId()).stream()
            .filter(found -> found.flow().phase() == PaymentPhase.WRAPPING)
            .flatMap(found -> flows.handedRow(found.first().id(), found.flow()).filter(row -> tabId.equals(row.handoff().tab()))
                .filter(row -> !reused(found, row, caller, tabId))
                .map(row -> new Handed(found, row)).stream())
            .findFirst()
            .orElse(null)));
    }


    @Override
    public Decision decide(AgentExecution caller, String tabId, PageRead read, List<PageStep> steps) {
        if (tabId == null) {
            return Decision.NONE;
        }
        Long userId = caller.userId();
        Optional<Handed> handed = handed(caller, tabId);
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
