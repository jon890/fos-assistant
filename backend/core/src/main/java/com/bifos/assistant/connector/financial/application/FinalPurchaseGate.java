package com.bifos.assistant.connector.financial.application;

import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.action.application.StoppedSubtaskActions;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.connector.financial.config.ConnectorFinancialProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import org.springframework.stereotype.Component;

/** 웹 승인 카드와 검증한 주문서가 배포되기 전에는 결제 실행을 닫아 둔다. */
@Component
@RequiredArgsConstructor
public class FinalPurchaseGate {
    private final ConnectorApprovalBrowser browsers;
    private final StoppedSubtaskActions subtasks;

    private final LiveProperties<ConnectorFinancialProperties> properties;


    public boolean enabled() {
        return properties.current().finalPurchaseEnabled();
    }


    public void requireAvailable(ConnectorAction action) {
        ConnectorExecutionCurrent.require(enabled() && !browsers.held(action.userId()) && !subtasks.stopped(action));
    }
}
