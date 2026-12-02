package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.runcard.application.BrowserRunTabs;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.dto.TurnClosed;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * turn 이 닫히면 그 turn 의 실행(트리의 루트)의 브라우저 카드 탭을 끝난 것으로 알린다(docs/features/connectors/chat-service-connection/design.md
 * 의 「PR5 브라우저 카드」). 닫는 스레드에서 차례로 불리므로 데이터베이스를 읽지 않고 메모리만 바꾼다. 뒤에 불릴 리스너(다음 turn 열기)를 늦추지
 * 않으려는 것이다. 열린 사람 카드가 있는지는 {@link BrowserRunTabs} 가 읽을 때 본다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserRunEnds {

    private final TurnCancellation turns;
    private final BrowserRunTabs runTabs;


    @PostConstruct
    void listenToTurnClose() {
        turns.addCloseListener(this::onTurnClosed);
    }


    void onTurnClosed(TurnClosed closed) {
        if (closed.executionId() == null) {
            return;
        }
        runTabs.runEnded(closed.executionId());
    }
}
