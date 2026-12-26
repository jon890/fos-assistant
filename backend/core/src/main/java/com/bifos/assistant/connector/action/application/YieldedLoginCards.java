package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.action.application.dto.OpenedLoginDocument;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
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
     * @param before 넘길 때 그 탭에 있던 문서가 열린 시각. 읽지 못했으면 0 이고 그 탭은 풀지 않는다
     * @param opened 그 turn 이 연 새 문서가 열린 시각. 아직 열지 않았으면 0 이다
     */
    private record Taker(Long cardId, Long userId, String tab, Long treeRootId, String work, double before, double opened) {

        private boolean of(BrowserKey key, String each) {
            return userId.equals(key.userId()) && work.equals(key.work()) && each.equals(tab);
        }
    }


    /**
     * 그 카드의 자리를 그 turn 에 내준다.
     *
     * @param before 그 카드의 탭에 지금 있는 문서가 열린 시각({@code performance.timeOrigin}). 읽지 못했으면 0 이다
     */
    public void yieldTo(ConnectorAction card, Long treeRootId, BrowserKey work, double before) {
        takers.values().removeIf(taker -> !running(taker));
        takers.put(card.publicId(), new Taker(card.id(), card.userId(), card.handoff().tab(), treeRootId, work.work(), before, 0));
    }


    /**
     * 넘겨받은 turn 이 주소로 간 탭이 자리를 잡았다. 넘길 때와 다른 문서일 때만 그 문서를 적는다. {@code #} 뒤만 바뀐 이동은 문서와 사람이 적어 둔 값이 그대로 남는다.
     * 한 번 적은 뒤에는 {@code #} 가 있는 주소로 다시 적지 않는다. 앞 화면으로 돌아간 문서에서 그 안으로만 옮겼을 수 있다.
     */
    void settled(BrowserKey key, String tab, String url, double document) {
        takers.replaceAll((card, taker) -> !taker.of(key, tab) || taker.before() <= 0 || document <= 0 || document == taker.before()
            || taker.opened() > 0 && url.contains("#") ? taker
                : new Taker(taker.cardId(), taker.userId(), tab, taker.treeRootId(), taker.work(), taker.before(), document));
    }


    /** 그 turn 이 읽어도 되는 새 문서다. 새 문서를 열지 않았거나 turn 이 끝났으면 빈 값이다. */
    Optional<OpenedLoginDocument> opened(BrowserKey key, String tab) {
        return takers.values().stream().filter(taker -> taker.of(key, tab) && taker.opened() > 0 && running(taker))
            .map(taker -> new OpenedLoginDocument(taker.cardId(), taker.opened())).findFirst();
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
