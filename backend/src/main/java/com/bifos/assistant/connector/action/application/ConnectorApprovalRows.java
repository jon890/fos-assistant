package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 판정이 만든 승인 줄을 인자 원문과 함께 저장한다. {@code "pending": "replace"} 를 선언한 도구면 그 전에 앞 카드를 닫는다.
 *
 * <p>앞 카드는 같은 사용자의 같은 플러그인, 같은 도구에서 아직 {@code PENDING} 인 줄이다. 시스템이 실행하지 않고 끝낸
 * {@code REJECTED}({@link #REPLACED})로 닫는다. 이미 {@code EXECUTING} 인 줄과 다른 사용자의 줄은 건드리지
 * 않는다(spending-review 설계 「앞 카드 닫기」). 잠그는 순서는 승인과 같이 사용자 행 다음 승인 줄이다. 그래서 앞 줄을 승인하는
 * 쪽이 먼저 잠갔으면 여기서 기다렸다가 {@code EXECUTING} 이 된 줄을 보지 않고, 여기가 먼저면 승인하는 쪽이 닫힌 줄을 읽는다.
 */
@Component
public class ConnectorApprovalRows {
    /** 새 승인 줄이 생겨 닫은 앞선 승인 대기 줄의 {@code errorCode} 다. */
    public static final String REPLACED = "replaced";

    private final ConnectorActionRepository actions;
    private final AppUserRepository users;
    private final ConnectorActionBodies bodies;
    private final ConnectorActionSignals signals;
    private final ConnectorWorkLogs workLogs;


    public ConnectorApprovalRows(
        ConnectorActionRepository actions,
        AppUserRepository users,
        ConnectorActionBodies bodies,
        ApplicationEventPublisher events,
        NotificationService notifications,
        ConversationNotices conversations,
        ConnectorWorkLogs workLogs) {
        this.actions = actions;
        this.users = users;
        this.bodies = bodies;
        this.signals = new ConnectorActionSignals(events, notifications, conversations);
        this.workLogs = workLogs;
    }


    /**
     * 승인 줄이 아닌 판정 줄을 저장한다. 허용한 쓰기면 같은 트랜잭션에서 작업 기록을 쓴다(ADR-20261203 / work-log). 기록이 실패하면 예외가 나가
     * 트랜잭션과 함께 줄도 되돌려진다.
     */
    public ConnectorAction storeDecided(ConnectorAction action, AgentExecution origin, Optional<ToolPolicy> declared, String argsJson) {
        return workLogs.storeDecided(action, origin, declared, argsJson);
    }


    /**
     * 승인 줄을 저장하고 인자 원문을 봉인한다. 부르는 쪽의 트랜잭션 안에서 부른다. 닫은 앞 카드의 사건은 커밋한 뒤에 낸다.
     *
     * @param declared 그 호출의 도구 선언. 확인하지 못했으면 빈 값이고 앞 카드를 닫지 않는다
     */
    public ConnectorAction storePending(ConnectorAction action, String argsJson, Optional<ToolPolicy> declared, Instant now) {
        if (declared.map(ToolPolicy::replacesPending).orElse(false) && action.toolName() != null) {
            users.findByIdForUpdate(action.userId()).orElseThrow();
            List<ConnectorAction> previous = actions.findByUserIdAndConnectorIdAndToolNameAndStatusForUpdate(
                action.userId(), action.connectorId(), action.toolName(), ActionStatus.PENDING);
            previous.forEach(row -> row.refuse(REPLACED, now));
            signals.publishAfterCommit(actions.saveAll(previous));
        }
        ConnectorAction stored = actions.saveAndFlush(action);
        bodies.sealArgs(stored, argsJson);
        return stored;
    }
}
