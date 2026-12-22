package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 화면 조작 중 사람에게 넘긴 탭과 비서가 넘긴 화면을 대화의 넘기기 카드에 연결한다. */
@Component
@RequiredArgsConstructor
class BrowserTabRequester implements BrowserTabRequests {
    private final ControlPlaneApprovals approvals;


    @Override
    public boolean handOff(CurrentUser user, Long originExecutionId, String tabId) {
        return approvals.handOffBrowser(user, originExecutionId, tabId);
    }


    @Override
    public boolean handedOff(CurrentUser user, String tabId) {
        return approvals.handedOff(user, tabId);
    }


    @Override
    public ScreenHandoff handOffScreen(CurrentUser user, Long originExecutionId, String tabId, String needWire, String guide, String reason, boolean userAsked) {
        HandoffNeed need = HandoffNeed.fromWire(needWire).filter(ControlPlaneApprovals.SCREEN_NEEDS::contains)
            .orElseThrow(() -> new IllegalArgumentException("screen handoff need is not valid"));
        return approvals.handOffScreen(user, originExecutionId, tabId, need, guide, reason, userAsked);
    }
}
