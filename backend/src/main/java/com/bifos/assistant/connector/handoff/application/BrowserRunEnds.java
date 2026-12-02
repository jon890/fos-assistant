package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.runcard.application.BrowserRunTabs;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.dto.TurnClosed;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * turn 이 닫히면 그 실행 트리의 브라우저 카드 탭을 끝난 것으로 알린다(docs/features/connectors/chat-service-connection/design.md 의 「PR5 브라우저
 * 카드」). 열린 사람 카드가 없으면 {@link BrowserRunTabs} 가 바로 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserRunEnds {

    private final TurnCancellation turns;
    private final AgentExecutionRepository executions;
    private final BrowserRunTabs runTabs;


    @PostConstruct
    void listenToTurnClose() {
        turns.addCloseListener(this::onTurnClosed);
    }


    void onTurnClosed(TurnClosed closed) {
        if (closed.executionId() == null) {
            return;
        }
        Long root = executions.findById(closed.executionId()).map(AgentExecution::treeRootId).orElse(closed.executionId());
        runTabs.runEnded(root);
    }
}
