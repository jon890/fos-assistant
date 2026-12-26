package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.shared.util.Sha256;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 한 실행이 한 탭에서 화면 조작으로 넘긴 카드들이다. 열린 카드는 하나라 같은 요청을 다시 불러도 그 카드를 쓰고, 닫힌 뒤에 다시 넘기면 새 카드를 연다.
 *
 * <p>새 카드의 중복 키에는 바로 앞에 닫힌 카드의 번호를 더한다. 주문서 요약은 모델이 다시 부를 때 글이 달라질 수 있고 문서는 새로 고치면 바뀌어, 그것을 키로 쓰면 같은 요청에
 * 카드가 둘 생길 수 있다. 같은 주문을 두 번 넘기는 것은 키가 아니라 결제 넘기기의 거절이 막는다. 사용자 줄을 잠근 트랜잭션 안에서 부른다.
 */
@Component
@RequiredArgsConstructor
public class BrowserHandoffCards {
    private final ConnectorActionRepository actions;


    /** 먼저 넘긴 것부터 모두다. 앞의 것은 모두 닫혔고 마지막 것만 열려 있을 수 있다. */
    public List<ConnectorAction> all(Long userId, Long executionId, String tab) {
        List<ConnectorAction> cards = new ArrayList<>();
        Optional<ConnectorAction> found = actions.findByDedupeKey(key(userId, executionId, tab, cards));
        while (found.isPresent()) {
            cards.add(found.get());
            found = actions.findByDedupeKey(key(userId, executionId, tab, cards));
        }
        return cards;
    }


    /** 지금 열린 카드다. */
    public static Optional<ConnectorAction> open(List<ConnectorAction> cards) {
        return cards.isEmpty() ? Optional.empty() : Optional.of(cards.getLast()).filter(card -> card.handoff() != null && card.handoff().closedAt() == null);
    }


    /** {@code cards} 다음에 열 카드의 중복 키다. */
    static String key(Long userId, Long executionId, String tab, List<ConnectorAction> cards) {
        return Sha256.hex("fos-browser-handoff:" + userId + ":" + executionId + ":" + tab + (cards.isEmpty() ? "" : ":after:" + cards.getLast().id()));
    }
}
