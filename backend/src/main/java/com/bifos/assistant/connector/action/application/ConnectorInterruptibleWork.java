package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.deploy.application.port.InterruptibleWork;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 사람이 승인해 외부 서비스에서 실행 중({@code EXECUTING})인 호출을 끊길 일로 센다(무중단 배포 스펙 REQ3, DECISION8).
 *
 * <p>승인을 기다리는 {@code PENDING} 과 사람 손을 기다리는 {@code WAITING} 은 저장돼 재시작에도 남으므로 세지 않는다.
 */
@Component
@RequiredArgsConstructor
class ConnectorInterruptibleWork implements InterruptibleWork {
    private final ConnectorActionRepository actions;


    @Override
    public Map<String, Integer> count() {
        return Map.of("EXECUTING_ACTIONS", Math.toIntExact(actions.countByStatus(ActionStatus.EXECUTING)));
    }
}
