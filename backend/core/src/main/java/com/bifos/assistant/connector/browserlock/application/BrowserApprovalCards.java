package com.bifos.assistant.connector.browserlock.application;

import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 차례를 쥔 일이 브라우저를 쓰는 승인 카드를 띄우면 그 순간 차례를 놓게 한다(docs/features/browser/browser-lock/design.md 의 「승인 카드를 띄운 순간」,
 * 스펙 DECISION22). 사람이 바로 승인해도 자기 카드에 "다른 작업이 쓰는 중이에요" 가 뜨지 않게 하려는 것이다. 승인 카드는 사람 차지를 만들지 않으므로 맡아
 * 둔 자리에 두지 않는다. 대화의 답이 그 뒤 브라우저를 다시 부르면 다시 청한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserApprovalCards {

    private final ConnectorActionRepository actions;
    private final AgentExecutionRepository executions;
    private final ConnectorCatalogCache catalog;
    private final BrowserTurnSeats seats;


    @EventListener
    public void onActionChanged(ConnectorActionChanged event) {
        try {
            actions.findByPublicId(event.actionId())
                .filter(action -> action.status() == ActionStatus.PENDING && (action.handoff() == null || action.handoff().need() == null)
                    && usesBrowser(action, catalog))
                .ifPresent(this::release);
        } catch (RuntimeException ex) {
            log.warn("browser turn release after approval card failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private void release(ConnectorAction card) {
        executions.findById(card.originExecutionId())
            .filter(execution -> Objects.equals(execution.userId(), card.userId()))
            .ifPresent(execution -> seats.release(card.userId(), BrowserTurnKeys.of(execution)));
    }


    /** 브라우저를 쓰는 승인 카드인가. 화면 조작 카드와 「내 브라우저」 를 쓰는 플러그인의 승인 카드다. 카탈로그를 읽지 못하면 놓지 않는다. */
    static boolean usesBrowser(ConnectorAction card, ConnectorCatalogCache catalog) {
        if (ControlPlaneActions.CONNECTOR_ID.equals(card.connectorId())) {
            return ControlPlaneActions.BROWSER_APPROVAL_TOOLS.contains(card.toolName());
        }
        return catalog.find(card.connectorId()).map(ConnectorManifest::ownerBrowser).orElse(false);
    }
}
