package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.application.BrowserTurns;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 사람이 로그인 카드에서 요청을 보낸 것을 브라우저 차례 줄에 알린다(docs/features/agent/multi-task-card/design.md 의 「브라우저 차례(PR3)」). 로그인을
 * 기다리며 차례를 쥔 쪽은 쥐는 시간을 다시 세고, 시간이 지나 차례를 놓은 쪽은 기다리는 줄의 맨 앞에 선다(스펙 DECISION22). 카드가 되풀이해 부르는 상태
 * 읽기는 사람이 손댄 것이 아니라 알리지 않는다. 실패해도 카드 요청은 그대로 한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HandoffLoginTurns {

    private final AgentExecutionRepository executions;
    private final BrowserTurns turns;


    /** 그 로그인 넘기기를 띄운 실행의 차례 열쇠에 사람이 손댔다고 알린다. */
    public void touched(ConnectorAction handoff) {
        try {
            if (handoff.originExecutionId() == null) {
                return;
            }
            executions.findById(handoff.originExecutionId())
                .filter(execution -> handoff.userId().equals(execution.userId()))
                .ifPresent(execution -> turns.loginActivity(execution.userId(), BrowserTurnKeys.of(execution)));
        } catch (RuntimeException ex) {
            log.warn("로그인 카드 요청을 브라우저 차례 줄에 알리지 못했다 kind={}", ex.getClass().getSimpleName());
        }
    }


    /**
     * 로그인을 마치고 이어 가는 turn 이 그 카드를 띄운 실행의 차례 자리를 물려받게 한다(multi-task-card 설계 「비서의 먼저 로그인(PR4)」). 이어 가는 turn 은 루트
     * 실행이 새로 생겨 열쇠가 다르다. 물려받지 않으면 카드를 띄운 turn 의 열쇠가 쓰지 않는 것으로 풀리고, 이어 가는 turn 은 그사이 줄에 선 일의 뒤에 선다.
     * 실패해도 이어 가기는 그대로 한다.
     */
    public void continued(Long userId, Long originExecutionId, Long executionId) {
        try {
            if (originExecutionId == null || executionId == null) {
                return;
            }
            var origin = executions.findById(originExecutionId).filter(execution -> userId.equals(execution.userId()));
            var next = executions.findById(executionId).filter(execution -> userId.equals(execution.userId()));
            if (origin.isPresent() && next.isPresent()) {
                turns.handOver(userId, BrowserTurnKeys.of(origin.get()), BrowserTurnKeys.of(next.get()));
            }
        } catch (RuntimeException ex) {
            log.warn("이어 가는 turn 에 브라우저 차례 자리를 넘기지 못했다 kind={}", ex.getClass().getSimpleName());
        }
    }


    /**
     * 카드를 닫기 전에 그 카드를 띄운 실행의 차례 자리를 붙잡는다. 닫은 뒤 이어 가는 turn 의 루트 실행이 생기기 전에 줄을 다시 보면 카드도 실행도 없어 자리를 잃는다.
     * {@link #continued} 가 넘기면 풀리고, 이어 가기가 넘기기 전에 끝나면 {@link #release} 로 놓는다.
     *
     * @return 붙잡은 열쇠. 붙잡지 않았으면 비었다
     */
    public Optional<String> hold(Long userId, Long originExecutionId) {
        try {
            if (originExecutionId == null) {
                return Optional.empty();
            }
            Optional<String> key = executions.findById(originExecutionId)
                .filter(execution -> userId.equals(execution.userId()))
                .map(BrowserTurnKeys::of);
            key.ifPresent(held -> turns.holdForHandOver(userId, held, true));
            return key;
        } catch (RuntimeException ex) {
            log.warn("이어 가기 전에 브라우저 차례 자리를 붙잡지 못했다 kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** {@link #hold} 로 붙잡은 자리를 놓고 줄을 다시 본다. 이미 넘긴 열쇠면 놓을 것이 없다. */
    public void release(Long userId, String key) {
        try {
            turns.holdForHandOver(userId, key, false);
            turns.refresh(userId);
        } catch (RuntimeException ex) {
            log.warn("붙잡은 브라우저 차례 자리를 놓지 못했다 kind={}", ex.getClass().getSimpleName());
        }
    }
}
