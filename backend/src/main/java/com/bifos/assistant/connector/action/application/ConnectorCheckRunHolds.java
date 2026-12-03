package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.chat.purge.application.port.CheckRunHolds;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 점검 자리에 승인이나 넘기기가 남았는지 답한다(ADR-20261203 / check-run-spot). 열린 상태는 대화 정리 작업이 보존하는 상태와 같고, 전하지 않은
 * 승인은 자동 turn 이 모델에게 전하는 끝난 상태만 본다. 거절과 만료는 자동 turn 으로 전하지 않아 기다리지 않는다.
 */
@Component
@RequiredArgsConstructor
class ConnectorCheckRunHolds implements CheckRunHolds {

    private static final Set<ActionStatus> OPEN = Set.of(ActionStatus.PENDING, ActionStatus.EXECUTING, ActionStatus.UNKNOWN,
        ActionStatus.WAITING);

    private static final Set<ActionStatus> DELIVERED_BY_TURN = Set.of(ActionStatus.SUCCEEDED, ActionStatus.FAILED,
        ActionStatus.UNKNOWN, ActionStatus.WAITING);

    private final ConnectorActionRepository actions;


    @Override
    @Transactional(readOnly = true)
    public boolean holds(Long conversationId) {
        return actions.holdsConversation(conversationId, OPEN, DELIVERED_BY_TURN);
    }
}
