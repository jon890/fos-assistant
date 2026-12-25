package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 카드와 승인 줄이 가리키는 브라우저를 정한다. 카드를 만든 실행이 맡은 일의 브라우저다(docs/features/browser/browser-per-subtask/design.md 의 「호출과
 * 소유권」). 만든 실행을 모르는 줄은 그 줄만의 열쇠를 써서 다른 일의 브라우저를 가리키지 않게 한다.
 */
@Component
@RequiredArgsConstructor
public class CardBrowserKeys {

    private final AgentExecutionRepository executions;


    public BrowserKey of(ConnectorAction card) {
        return of(card.userId(), card.originExecutionId(), card.publicId());
    }


    /** 카드 줄 대신 그 칸만 가진 쪽이 부른다. */
    public BrowserKey of(Long userId, Long originExecutionId, UUID cardId) {
        return ofExecution(userId, originExecutionId).orElseGet(() -> new BrowserKey(userId, BrowserTurnKeys.action(cardId)));
    }


    /** 그 사용자의 그 실행이 맡은 일의 브라우저다. 실행을 모르거나 남의 실행이면 비어 있다. */
    public Optional<BrowserKey> ofExecution(Long userId, Long executionId) {
        return executionId == null ? Optional.empty()
            : executions.findById(executionId).filter(execution -> userId.equals(execution.userId())).map(BrowserTurnKeys::browser);
    }
}
