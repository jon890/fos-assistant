package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.connector.action.domain.ActionWaiting;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorTabProtectionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 중계의 탭 닫기가 묻는 「사람이 쓰는 탭인가」 를 판정 줄로 답한다. 열린 넘기기 카드의 탭과 살아 있는 이어 가기 표식의 탭이다. 뜻은
 * {@code docs/features/browser/browser-cowork/spec.md} 의 REQ9, REQ11 이 갖는다.
 */
@Component
@RequiredArgsConstructor
public class ConnectorBrowserKeptTabs implements BrowserKeptTabs {

    private final ConnectorTabProtectionRepository actions;
    private final Clock clock;


    @Override
    public boolean kept(long userId, String tab, Instant since) {
        return protection(userId, tab, since, null) != BrowserTabProtection.FREE;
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


    @Override
    public Set<String> keptTabs(long userId, Instant since, BrowserTabScope scope) {
        Long conversationId = scope == null ? null : scope.conversationId();
        Long subtaskId = scope == null ? null : scope.subtaskId();
        return actions.tabProtections(userId, since, clock.instant(), ActionStatus.WAITING, ActionWaiting.AGENT, conversationId, subtaskId).stream()
            .filter(row -> ((Number)row[1]).intValue() != 1)
            .map(row -> (String)row[0])
            .collect(Collectors.toSet());
    }
}
