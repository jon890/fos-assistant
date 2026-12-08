package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.BlockedSites;
import com.bifos.assistant.browser.lock.application.BrowserWorkTabDriver;
import com.bifos.assistant.browser.lock.application.BrowserWorkTabs;
import com.bifos.assistant.browser.lock.application.dto.BrowserTabOpened;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.EarlierLoginCards;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.runtime.domain.KeptTabDetail;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 비서 일의 탭을 탭 도구에 연결한다(docs/features/browser/browser-lock/design.md 의 「비서 일의 탭」). 탭 열기는 그 일의 탭에서 주소를 바꾸고, 읽기와
 * 조작은 그 탭을 지금 탭으로 두며, {@code browser_tab_keep} 은 보여 주려고 그 탭을 남긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpBrowserWorkTabs {

    public static final String KEEP = "browser_tab_keep";

    private final BrowserWorkTabDriver driver;
    private final BrowserWorkTabs workTabs;
    private final BrowserTabControl tabs;
    private final BrowserToolAccess access;
    private final BrowserToolSites toolSites;
    private final EarlierLoginCards earlierLogins;


    /** 그 일이 그 탭을 쓴다. 앞 turn 로그인 카드가 남긴 탭이면 차례를 청하기 전에 그 카드를 닫고, 차례를 쥐었으면 그 일의 지금 탭으로 둔다. */
    public void tabUsed(McpCaller caller, String tabId) {
        earlierLogins.tabUsed(caller.originExecution(), tabId);
        workTabs.used(caller.user().id(), Optional.of(BrowserTurnKeys.of(caller.originExecution())), tabId);
    }


    /** 그 주소를 그 일의 탭에서 연다. 그 일의 탭이 없거나 지킬 탭이면 새 탭이다. */
    public Optional<BrowserTabOpened> open(McpCaller caller, String url, boolean start) {
        return driver.open(caller.user().id(), url, start);
    }


    /** 사용자가 보려고 시킨 화면이면 그 일의 탭 하나를 남긴다. 일이 끝나도 닫지 않는다. 그 일의 탭이 아니면 남기지 않는다. */
    public Map<String, Object> keep(McpCaller caller, String tabId) {
        Optional<Map<String, Object>> refused = access.turn(caller);
        if (refused.isPresent()) {
            return refused.get();
        }
        Long userId = caller.user().id();
        String site;
        try {
            site = tabs.list(userId).tabs().stream().filter(tab -> tab.id().equals(tabId)).findFirst().map(tab -> BlockedSites.host(tab.url())).orElse(null);
        } catch (RuntimeException ex) {
            log.warn("browser tab keep lookup failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            site = null;
        }
        if (site == null || !workTabs.keep(userId, null, tabId)) {
            return McpToolService.jsonFailure(Map.of("status", "not_work_tab", "message", "이 작업에서 연 탭이 아니라 남기지 않았다. 사용자의 탭은 그대로 열려 있다."),
                ToolFailureText.alternative("not_work_tab", "이 작업에서 연 탭의 tab_id 로 다시 부르거나 남기지 않고 끝낸다"));
        }
        toolSites.record(caller.executionId(), caller.context().toolCallId(), KeptTabDetail.format(tabId, site));
        return McpToolService.success("{\"status\":\"ok\",\"tab_id\":\"" + tabId.replace("\"", "") + "\"}");
    }
}
