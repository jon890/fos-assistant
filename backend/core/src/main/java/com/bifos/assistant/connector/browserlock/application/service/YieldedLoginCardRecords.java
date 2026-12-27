package com.bifos.assistant.connector.browserlock.application.service;

import com.bifos.assistant.connector.action.application.port.YieldedLoginCards;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 자리를 내준 카드를 메모리에만 적는다. 서버가 다시 뜨면 비어서 앞 카드가 자리를 되찾는다. */
@Component
@RequiredArgsConstructor
class YieldedLoginCardRecords implements YieldedLoginCards {

    private final AgentExecutionRepository executions;
    private final Clock clock;
    private final Map<UUID, Yielded> cards = new ConcurrentHashMap<>();


    /**
     * 자리를 내준 카드 하나다.
     *
     * @param treeRootId 자리를 받은 답의 실행 트리
     * @param activityAt 내줄 때 카드에 적혀 있던 마지막 요청 시각. 달라졌으면 사용자가 카드를 썼다
     */
    private record Yielded(ConnectorAction card, Long treeRootId, Instant activityAt, Instant at) {
    }


    @Override
    public void yieldTo(ConnectorAction card, AgentExecution taker) {
        cards.values().removeIf(yielded -> !live(yielded));
        cards.put(card.publicId(), new Yielded(card, taker.treeRootId(), card.loginActivityAt(), clock.instant()));
    }


    @Override
    public boolean yielded(ConnectorAction card) {
        Yielded yielded = cards.get(card.publicId());
        if (yielded == null) {
            return false;
        }
        if (card.handoff().closedAt() == null && yielded.activityAt().equals(card.loginActivityAt()) && live(yielded)) {
            return true;
        }
        cards.remove(card.publicId(), yielded);
        return false;
    }


    @Override
    public boolean yielded(ConnectorAction card, Instant screenActiveAt) {
        Yielded yielded = cards.get(card.publicId());
        if (yielded != null && screenActiveAt != null && !screenActiveAt.isBefore(yielded.at())) {
            cards.remove(card.publicId(), yielded);
        }
        return yielded(card);
    }


    @Override
    public List<ConnectorAction> takenBy(Long userId, Long treeRootId) {
        return cards.values().stream().filter(yielded -> yielded.card().userId().equals(userId) && yielded.treeRootId().equals(treeRootId) && live(yielded))
            .map(Yielded::card).toList();
    }


    @Override
    public List<Long> ids(Long userId) {
        return cards.values().stream().filter(yielded -> yielded.card().userId().equals(userId) && live(yielded)).map(yielded -> yielded.card().id()).toList();
    }


    @Override
    public void takeBack(UUID card) {
        cards.remove(card);
    }


    private boolean live(Yielded yielded) {
        return yielded.at().plus(LIMIT).isAfter(clock.instant()) && executions.existsRunningInTree(yielded.card().userId(), yielded.treeRootId());
    }
}
