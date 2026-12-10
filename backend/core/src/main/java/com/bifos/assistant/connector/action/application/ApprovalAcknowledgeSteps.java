package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 승인 줄의 확인(「닫기」)을 부르는 쪽 트랜잭션 안의 단계와 커밋 뒤 신호로 나눠 준다. 실행하지 못한 승인의 「다시 시도」 가 대기 줄에 글을 더하는 일과 확인을 한
 * 트랜잭션으로 묶을 때 쓴다(docs/features/admin/eval-screen-actions/design.md 의 「다시 시도」 2번과 5번). 「닫기」 단추 하나는 지금처럼
 * {@code ConnectorActionService.acknowledge} 가 맡는다.
 *
 * <p>사용자 행은 잠그지 않고 승인 줄만 잠근다. 지금 대화의 모델 바꾸기는 대화 줄 다음에 사용자 행을 잠그므로, 다시 시도가 사용자 행, 승인 줄, 대화 줄 순서로 잠그면
 * 두 요청이 서로를 기다린다. 같은 줄을 두 번 누른 요청은 승인 줄 잠금과 조건부 확인이 막는다. 지금 「닫기」 도 승인 줄만 잠근다.
 */
@Component
public class ApprovalAcknowledgeSteps {
    private static final String NOT_PENDING_MESSAGE = "this connector action is not waiting for approval";

    private final ConnectorActionRepository actions;
    private final ConnectorActionDetails details;
    private final ConnectorActionSignals signals;
    private final Clock clock;


    public ApprovalAcknowledgeSteps(
        ConnectorActionRepository actions,
        ConnectorCatalogCache catalog,
        ConnectorConnectionRepository connections,
        BrowserApprovalWake browserWake,
        ApplicationEventPublisher events,
        NotificationService notifications,
        ConversationNotices conversations,
        Clock clock) {
        this.actions = actions;
        this.details = new ConnectorActionDetails(actions, catalog, clock, connections, browserWake);
        this.signals = new ConnectorActionSignals(events, notifications, conversations);
        this.clock = clock;
    }


    /**
     * 그 승인 줄을 잠근다. 같은 줄을 두 번 누른 요청은 앞 요청이 커밋할 때까지 여기서 기다린다.
     *
     * @throws ApiException 없는 줄과 남의 줄은 {@code CONNECTOR_ACTION_NOT_FOUND}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ConnectorAction lock(CurrentUser user, UUID actionId) {
        return actions.findByPublicIdForUpdate(actionId)
            .filter(found -> found.userId().equals(user.id()))
            .orElseThrow(ConnectorActionDetails::notFound);
    }


    /**
     * {@link #lock} 으로 잠근 줄을 확인했다고 적는다. 결과를 모르는 줄과 시스템이 실행하지 못하고 닫은 줄만 받는다. 닫힘 신호는 내지 않는다. 커밋 뒤
     * {@link #published} 가 낸다.
     *
     * @throws ApiException 그 밖의 줄이나 이미 확인한 줄은 {@code CONNECTOR_ACTION_NOT_PENDING}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ConnectorAction acknowledge(ConnectorAction locked) {
        if (!acknowledgeable(locked)) {
            throw new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, NOT_PENDING_MESSAGE);
        }
        if (actions.acknowledge(locked.id(), locked.status(), clock.instant()) == 0) {
            throw new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, NOT_PENDING_MESSAGE);
        }
        return actions.findById(locked.id()).orElseThrow(ConnectorActionDetails::notFound);
    }


    /** 확인을 받는 줄인가. 결과를 모르는 줄과 시스템이 실행하지 못하고 닫은 줄이다. 「닫기」 단추의 길도 같은 기준을 쓴다. */
    public static boolean acknowledgeable(ConnectorAction action) {
        return action.status() == ActionStatus.UNKNOWN || ConnectorAction.unexecuted(action.status(), action.errorCode());
    }


    /** 확인을 커밋한 뒤 닫힘 신호를 내고 화면에 보일 줄을 돌려준다. */
    public ConnectorActionView published(ConnectorAction acknowledged) {
        signals.publish(acknowledged);
        return details.view(acknowledged);
    }
}
