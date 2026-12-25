package com.bifos.assistant.connector.browserlock.application;

import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.chat.turn.application.port.CardTurnSeats;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 카드 글로 열린 답이 그 카드를 띄운 실행의 브라우저 자리를 물려받게 한다. 카드를 닫을 때 붙잡은 표도 이때 풀린다. 물려받지 않으면 앞 답이 끝난 뒤에도 표가 남아 새 답이 자기
 * 대화가 붙잡은 자리 뒤에서 기다린다. 하위 작업은 같은 열쇠로 이어 가므로 여기서 넘기지 않는다. 앞 답의 다른 카드가 열려 있거나 이어 갈 자리를 붙잡고
 * 있으면 넘기지 않는다.
 */
@Component
@RequiredArgsConstructor
class CardTurnSeatHandOver implements CardTurnSeats {

    private final AgentExecutionRepository executions;
    private final ConnectorHandoffRepository handoffs;
    private final BrowserTurns turns;


    @Override
    public void started(Long userId, Long conversationId, List<Long> originExecutionIds, Long rootExecutionId) {
        originExecutionIds.stream()
            .flatMap(id -> executions.findById(id).stream())
            .filter(origin -> Objects.equals(origin.userId(), userId) && Objects.equals(origin.conversationId(), conversationId)
                && origin.subtaskId() == null)
            .collect(Collectors.groupingBy(AgentExecution::treeRootId, LinkedHashMap::new, Collectors.summingInt(origin -> 1)))
            .forEach((root, texts) -> turns.handOverCardTurn(userId, BrowserTurnKeys.root(root), BrowserTurnKeys.root(rootExecutionId), texts,
                !handoffs.findOpenInTree(root).isEmpty()));
    }
}
