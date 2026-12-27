package com.bifos.assistant.connector.browserlock.application;

import com.bifos.assistant.browser.application.port.BrowserWorkConversations;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 브라우저 차례 줄의 열쇠에서 그 일을 시킨 대화를 찾는다. 열쇠는 서버가 실행 행에서 만들고 모델이 보낸 값이 섞이지 않는다. 저장된 행만 읽어 서버를 다시 켠 뒤에도 같은
 * 답을 준다. 모두 그 사용자의 행에서만 고른다.
 */
@Component
@RequiredArgsConstructor
public class ConnectorBrowserWorkConversations implements BrowserWorkConversations {

    private final DelegatedSubtaskRepository subtasks;
    private final AgentExecutionRepository executions;
    private final ConnectorActionRepository actions;
    private final ProductOfferRepository offers;


    @Override
    @Transactional(readOnly = true)
    public Optional<Long> conversationOf(BrowserKey browserKey) {
        Long userId = browserKey.userId();
        String work = browserKey.work();
        Optional<Long> subtaskId = BrowserTurnKeys.subtaskId(work);
        if (subtaskId.isPresent()) {
            return subtasks.findById(subtaskId.get()).filter(row -> Objects.equals(row.userId(), userId)).map(DelegatedSubtask::conversationId);
        }
        Optional<UUID> actionId = BrowserTurnKeys.actionId(work);
        if (actionId.isPresent()) {
            return actions.findByPublicId(actionId.get()).filter(action -> Objects.equals(action.userId(), userId)).map(ConnectorAction::conversationId);
        }
        Optional<UUID> offerId = BrowserTurnKeys.offerId(work);
        if (offerId.isPresent()) {
            return offers.findByPublicIdAndUserId(offerId.get(), userId).map(ProductOffer::conversationId);
        }
        return BrowserTurnKeys.rootId(work).flatMap(executions::findById).filter(run -> Objects.equals(run.userId(), userId))
            .map(AgentExecution::conversationId);
    }
}
