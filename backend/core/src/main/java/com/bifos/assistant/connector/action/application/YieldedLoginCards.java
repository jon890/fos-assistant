package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.action.application.dto.YieldedLoginTab;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 사람이 같은 로그인을 다시 부탁해 새 카드에 자리를 내준 로그인 카드다(docs/features/browser/browser-lock/design.md 의 "열린 로그인 카드의 교체").
 *
 * <p>자리를 내준 카드는 사람 차지를 만들지 않아, 넘겨받은 turn 이 로그인 화면을 새로 연다. 새 카드가 뜰 때 앞 카드를 한 트랜잭션에서 닫는다. 그 turn 이 새 카드를
 * 띄우지 못하고 끝나면 앞 카드가 다시 자리를 쥔다. 그래서 메모리에만 두고, 넘겨받은 turn 이 도는 동안만 참이다.
 */
@Component
@RequiredArgsConstructor
public class YieldedLoginCards {

    private final AgentExecutionRepository executions;
    private final Map<UUID, Taker> takers = new ConcurrentHashMap<>();


    /**
     * 자리를 넘겨받은 turn 이다.
     *
     * @param work 그 turn 의 차례 열쇠. 실행 트리마다 다르다
     * @param tabs 그 카드의 탭과 그 탭이 연 창마다, 넘길 때 있던 문서가 열린 시각. 읽지 못했으면 0 이고 그 탭은 풀지 않는다
     */
    private record Taker(Long cardId, Long userId, Map<String, Double> tabs, Long treeRootId, String work) {
    }


    /**
     * 그 카드의 자리를 그 turn 에 내준다.
     *
     * @param tabs 그 카드의 탭과 그 탭이 연 창마다, 지금 있는 문서가 열린 시각({@code performance.timeOrigin}). 읽지 못했으면 0 이다
     */
    public void yieldTo(ConnectorAction card, Long treeRootId, BrowserKey work, Map<String, Double> tabs) {
        takers.values().removeIf(taker -> !running(taker));
        takers.put(card.publicId(), new Taker(card.id(), card.userId(), Map.copyOf(tabs), treeRootId, work.work()));
    }


    /** 자리를 내준 카드의 탭과 그 탭이 연 창이다. 넘겨받은 turn 이 도는 동안만 있다. */
    Set<String> tabs(Long userId) {
        return takers.values().stream().filter(taker -> taker.userId().equals(userId) && running(taker))
            .flatMap(taker -> taker.tabs().keySet().stream()).collect(Collectors.toUnmodifiableSet());
    }


    /** 그 일이 자리를 넘겨받은 카드의 탭이고, 넘길 때의 문서를 알면 그 탭이다. turn 이 끝났으면 빈 값이다. */
    Optional<YieldedLoginTab> taken(BrowserKey key, String tab) {
        return takers.values().stream()
            .filter(taker -> taker.userId().equals(key.userId()) && taker.work().equals(key.work()) && taker.tabs().getOrDefault(tab, 0.0) > 0 && running(taker))
            .map(taker -> new YieldedLoginTab(taker.cardId(), taker.tabs().get(tab))).findFirst();
    }


    /** 그 열린 카드가 자리를 내준 채인가. 넘겨받은 turn 이 끝났으면 거짓이다. */
    public boolean yielded(ConnectorAction card) {
        Taker taker = takers.get(card.publicId());
        if (taker == null) {
            return false;
        }
        if (running(taker)) {
            return true;
        }
        takers.remove(card.publicId(), taker);
        return false;
    }


    private boolean running(Taker taker) {
        return executions.existsRunningInTree(taker.userId(), taker.treeRootId());
    }
}
