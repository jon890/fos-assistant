package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.action.application.dto.OpenedLoginDocument;
import com.bifos.assistant.connector.action.application.port.PaymentWrappingTabs;
import com.bifos.assistant.connector.action.domain.ActionWaiting;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorTabProtectionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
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
    private final ObjectProvider<PaymentWrappingTabs> paymentWrapping;
    private final YieldedLoginCards yields;


    @Override
    public boolean kept(long userId, String tab, Instant since) {
        return protection(userId, tab, since, null) != BrowserTabProtection.FREE;
    }


    @Override
    public BrowserTabProtection protection(long userId, String tab, Instant since, BrowserTabScope scope) {
        Long conversationId = scope == null ? null : scope.conversationId();
        Long subtaskId = scope == null ? null : scope.subtaskId();
        return switch (actions.tabProtection(userId, tab, since, clock.instant(), ActionStatus.WAITING, ActionWaiting.AGENT, conversationId, subtaskId, Set.of())) {
            case 0 -> BrowserTabProtection.FREE;
            case 1 -> BrowserTabProtection.PURCHASE;
            default -> wrapping(userId, conversationId, subtaskId).contains(tab) ? BrowserTabProtection.PURCHASE : BrowserTabProtection.KEPT;
        };
    }


    @Override
    public Set<String> keptTabs(long userId, Instant since, BrowserTabScope scope) {
        Long conversationId = scope == null ? null : scope.conversationId();
        Long subtaskId = scope == null ? null : scope.subtaskId();
        Set<String> kept = actions.tabProtections(userId, since, clock.instant(), ActionStatus.WAITING, ActionWaiting.AGENT, conversationId, subtaskId)
            .stream()
            .filter(row -> ((Number)row[1]).intValue() != 1)
            .map(row -> (String)row[0])
            .collect(Collectors.toCollection(HashSet::new));
        if (!kept.isEmpty()) {
            kept.removeAll(wrapping(userId, conversationId, subtaskId));
        }
        return kept;
    }


    @Override
    public void settled(BrowserKey browserKey, String tab, String url, double document) {
        yields.settled(browserKey, tab, url, document);
    }


    @Override
    public OptionalDouble openedDocument(BrowserKey browserKey, String tab, Instant since) {
        Optional<OpenedLoginDocument> opened = yields.opened(browserKey, tab);
        // 새 카드나 다른 카드도 그 탭을 지키면 풀지 않는다
        return opened.isPresent() && actions.tabProtection(browserKey.userId(), tab, since, clock.instant(), ActionStatus.WAITING, ActionWaiting.AGENT, null,
            null, Set.of(opened.get().cardId())) == 0 ? OptionalDouble.of(opened.get().document()) : OptionalDouble.empty();
    }


    /**
     * 그 범위에서 결제 뒤 정리 중인 묶음의 넘긴 탭이다. 정리 중에도 승인 줄은 인증 기다림으로 남아 그 탭을 지키지만, 그 범위의 확정 판단과 팝업 정리는 그 탭을 읽고 조작해야
     * 하므로 구매 넘김 범위의 탭으로 낮춘다. 범위가 없으면(탭 닫기) 낮추지 않는다.
     */
    private Set<String> wrapping(long userId, Long conversationId, Long subtaskId) {
        PaymentWrappingTabs tabs = paymentWrapping.getIfAvailable();
        if (tabs == null || conversationId == null && subtaskId == null) {
            return Set.of();
        }
        return tabs.wrappingTabs(userId, conversationId, subtaskId);
    }
}
