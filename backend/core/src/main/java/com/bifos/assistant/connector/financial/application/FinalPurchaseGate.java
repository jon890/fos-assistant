package com.bifos.assistant.connector.financial.application;

import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.action.application.StoppedSubtaskActions;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 최종 결제 실행 직전에 사람이 브라우저를 쥐고 있거나 하위 작업이 멈췄으면 닫는다.
 *
 * <p>최종 결제 승인 길 자체는 늘 켜져 있다(사용자 결정 2026-12-10).
 */
@Component
@RequiredArgsConstructor
public class FinalPurchaseGate {
    private final ConnectorApprovalBrowser browsers;
    private final StoppedSubtaskActions subtasks;


    public void requireAvailable(ConnectorAction action) {
        ConnectorExecutionCurrent.require(!browsers.held(action.userId()) && !subtasks.stopped(action));
    }
}
