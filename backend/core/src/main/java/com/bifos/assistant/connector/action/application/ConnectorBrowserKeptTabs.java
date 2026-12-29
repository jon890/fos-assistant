package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.connector.action.application.port.PaymentWrappingTabs;
import com.bifos.assistant.connector.action.domain.ActionWaiting;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorTabProtectionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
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
    /** 세지 않을 줄이 없을 때 넘기는 번호다. 빈 목록은 SQL 의 {@code in} 에 넣지 않는다. */
    private static final Set<Long> NONE = Set.of(0L);

    private final ConnectorTabProtectionRepository actions;
    private final Clock clock;
    private final ObjectProvider<PaymentWrappingTabs> paymentWrapping;


    @Override
    public boolean kept(long userId, String tab, Instant since) {
        return protection(userId, tab, since, null) != BrowserTabProtection.FREE;
    }


    @Override
    public BrowserTabProtection protection(long userId, String tab, Instant since, BrowserTabScope scope) {
        Long conversationId = scope == null ? null : scope.conversationId();
        Long subtaskId = scope == null ? null : scope.subtaskId();
        return switch (actions.tabProtection(userId, tab, since, clock.instant(), ActionStatus.WAITING, ActionWaiting.AGENT, conversationId, subtaskId)) {
            // 승인 카드 없이 넘긴 주문서는 마침 단추로 카드가 닫혀 지키는 줄이 없다. 정리 중이면 그 범위의 팝업 정리가 조작할 탭이다
            case 0 -> wrapping(userId, conversationId, subtaskId).contains(tab) ? BrowserTabProtection.PURCHASE : BrowserTabProtection.FREE;
            case 1 -> BrowserTabProtection.PURCHASE;
            default -> wrapping(userId, conversationId, subtaskId).contains(tab) ? BrowserTabProtection.PURCHASE : BrowserTabProtection.KEPT;
        };
    }


    @Override
    public Set<String> keptTabs(long userId, Instant since, BrowserTabScope scope) {
        // 화면 조작은 구매를 이어 가는 탭을 다루지 않으므로 범위를 비워 그 탭까지 지킨다
        BrowserTabScope purchase = scope == null || scope.acting() ? new BrowserTabScope(null, null) : scope;
        Set<String> kept = kept(userId, since, purchase, NONE);
        if (kept.isEmpty() || scope == null) {
            return kept;
        }
        Set<Long> left = left(userId, scope.conversationId(), scope.subtaskId());
        if (!left.isEmpty()) {
            // 탭을 통째로 빼지 않는다. 같은 탭을 다른 카드가 지키면 그대로 지킨다
            kept = kept(userId, since, purchase, left);
        }
        kept.removeAll(wrapping(userId, purchase.conversationId(), purchase.subtaskId()));
        return kept;
    }


    private Set<String> kept(long userId, Instant since, BrowserTabScope scope, Set<Long> left) {
        return actions.tabProtections(userId, since, clock.instant(), ActionStatus.WAITING, ActionWaiting.AGENT, scope.conversationId(), scope.subtaskId(), left)
            .stream()
            .filter(row -> ((Number)row[1]).intValue() != 1)
            .map(row -> (String)row[0])
            .collect(Collectors.toCollection(HashSet::new));
    }


    /**
     * 만료된 결제 화면을 떠나 비서가 주문 내역을 연 넘기기 줄이다. 읽기와 구매가 아닌 조작에서만 세지 않고 {@link #protection} 은 그대로 두어, 구매 조작과 탭 닫기는 카드가
     * 닫힐 때까지 막는다.
     */
    private Set<Long> left(long userId, Long conversationId, Long subtaskId) {
        PaymentWrappingTabs tabs = paymentWrapping.getIfAvailable();
        return tabs == null || conversationId == null && subtaskId == null ? Set.of() : tabs.leftHandoffs(userId, conversationId, subtaskId);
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
