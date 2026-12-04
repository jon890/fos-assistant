package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 화면 조작 중 사람에게 넘긴 탭을 대화의 넘기기 카드에 연결한다. */
@Component
@RequiredArgsConstructor
class BrowserTabRequester implements BrowserTabRequests {
    private final ControlPlaneApprovals approvals;


    @Override
    public boolean handOff(CurrentUser user, Long originExecutionId, String tabId) {
        return approvals.handOffBrowser(user, originExecutionId, tabId);
    }
}
