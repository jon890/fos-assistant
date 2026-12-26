package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Map;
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


    /** 자리를 넘겨받은 turn 이다. {@code replaced} 는 그 turn 이 카드의 탭을 새 문서로 보냈는가다. */
    private record Taker(Long cardId, Long userId, Long conversationId, String tab, Long treeRootId, boolean replaced) {

        private Taker replacing() {
            return new Taker(cardId, userId, conversationId, tab, treeRootId, true);
        }
    }


    /** 그 카드의 자리를 그 turn 에 내준다. */
    public void yieldTo(ConnectorAction card, Long treeRootId) {
        takers.values().removeIf(taker -> !running(taker));
        takers.put(card.publicId(), new Taker(card.id(), card.userId(), card.conversationId(), card.handoff().tab(), treeRootId, false));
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


    /** 그 탭이 새 문서로 바뀌었다. 사람이 앞 화면에 적어 둔 값은 앞 문서와 함께 없어졌다. */
    void replaced(Long userId, String tab) {
        takers.replaceAll((card, taker) -> taker.userId().equals(userId) && tab.equals(taker.tab()) ? taker.replacing() : taker);
    }


    /**
     * 그 대화의 답이 탭을 읽어도 되는 카드 번호다. 자리를 내줬고, 넘겨받은 turn 이 그 탭을 새 문서로 보낸 뒤에만 든다. 그 전의 화면에는 사람이 적어 둔 아이디가 남아 있을
     * 수 있다. turn 이 끝난 카드는 빠진다.
     */
    Set<Long> readable(Long userId, Long conversationId) {
        return takers.values().stream()
            .filter(taker -> taker.replaced() && taker.userId().equals(userId) && taker.conversationId().equals(conversationId) && running(taker))
            .map(Taker::cardId).collect(Collectors.toSet());
    }


    private boolean running(Taker taker) {
        return executions.existsRunningInTree(taker.userId(), taker.treeRootId());
    }
}
