package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.connector.action.domain.ActionWaiting;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 중계의 탭 닫기가 묻는 「사람이 쓰는 탭인가」 를 판정 줄로 답한다. 열린 넘기기 카드의 탭과 살아 있는 이어 가기 표식의 탭이다. 뜻은
 * {@code docs/features/browser/browser-cowork/spec.md} 의 REQ9, REQ11 이 갖는다. 닫기 판정({@link #kept})은 그 탭을 가리키는 기다리는 화면 조작 카드도
 * 지킨다. 그 카드를 승인하면 그 탭에서 조작한다(docs/features/browser/browser-lock/spec.md 의 DECISION22).
 */
@Component
@RequiredArgsConstructor
public class ConnectorBrowserKeptTabs implements BrowserKeptTabs {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ConnectorActionRepository actions;
    private final Clock clock;


    @Override
    public boolean kept(long userId, String tab, Instant since) {
        return protection(userId, tab, since, null) != BrowserTabProtection.FREE || pendingPageAct(userId, tab);
    }


    /** 그 탭을 가리키는 기다리는 화면 조작 카드가 있는가. 인자를 읽지 못한 카드는 그 탭을 가리키지 않는 것으로 본다. 사용자마다 기다리는 카드는 몇 줄뿐이다. */
    private boolean pendingPageAct(long userId, String tab) {
        Instant now = clock.instant();
        return actions.findByUserIdAndStatusOrderByIdAsc(userId, ActionStatus.PENDING).stream()
            .filter(action -> ControlPlaneActions.BROWSER_APPROVAL_TOOLS.contains(action.toolName()) && action.expiresAt().isAfter(now))
            .flatMap(action -> action.executableArgs().stream())
            .anyMatch(args -> tab.equals(JSON.readTree(args).path("tab_id").asString("")));
    }


    @Override
    public BrowserTabProtection protection(long userId, String tab, Instant since, BrowserTabScope scope) {
        Long conversationId = scope == null ? null : scope.conversationId();
        Long subtaskId = scope == null ? null : scope.subtaskId();
        return switch (actions.tabProtection(userId, tab, since, clock.instant(), ActionStatus.WAITING, ActionWaiting.AGENT, conversationId, subtaskId)) {
            case 0 -> BrowserTabProtection.FREE;
            case 1 -> BrowserTabProtection.PURCHASE;
            default -> BrowserTabProtection.KEPT;
        };
    }
}
