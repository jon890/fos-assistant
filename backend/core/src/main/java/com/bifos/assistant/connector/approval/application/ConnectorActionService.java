package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.action.application.StoppedSubtaskActions;
import com.bifos.assistant.connector.approval.application.port.OfferApprovals;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;

import com.bifos.assistant.connector.action.application.ConnectorWorkLogs;
import com.bifos.assistant.connector.action.application.BrowserApprovalWake;
import com.bifos.assistant.connector.action.application.ConnectorActionDetails;
import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.action.application.ConnectorActionSignals;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.financial.application.EvaluationSpendGuard;
import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionResult;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.approval.application.dto.ConnectorConversationGrantView;
import com.bifos.assistant.connector.approval.application.dto.ConnectorGrantView;
import com.bifos.assistant.connector.action.application.dto.PendingApproval;
import com.bifos.assistant.connector.connection.application.port.ConnectionApprovals;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.ListedTools;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.application.ControlPlaneApprovals;
import com.bifos.assistant.connector.action.domain.type.GrantPeriod;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorConversationGrantRepository;
import com.bifos.assistant.connector.action.infra.ConnectorToolGrantRepository;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 승인 줄의 승인과 거절, 승인한 호출의 실행, 상시 허락, 만료를 맡는다(ADR-050).
 *
 * <p>계약은 {@code docs/features/connectors/connector-policy/flow.md} 의 「플러그인 승인」 이 갖는다. 줄의 주인만 다룬다. 남의 줄은 관리자에게도 없는 줄과 같은 응답이다. 인자 원문과 실행 결과는 로그에 싣지 않는다.
 *
 * <p>한 번만 실행하는 것은 두 가지로 지킨다. {@code PENDING} 에서 {@code EXECUTING} 으로 가는 전이를 행 잠금 아래에서 하고, 그 전이를 커밋한 뒤에만 실행을 보낸다. 실행을 보낸 뒤 서버가 죽어도 그 줄은 {@code PENDING} 으로 돌아가지 않는다. 사건은 줄을 커밋한 뒤에 낸다.
 */
@Service
public class ConnectorActionService implements ConnectionApprovals {
    /** 맡긴 일을 그만둬 시스템이 거절한 승인 줄의 까닭이다. 다른 까닭 값은 {@code ConnectorAction} 의 상수가 갖는다. */
    public static final String TASK_STOPPED = ConnectorAction.TASK_STOPPED;

    /** 만료한 승인 줄을 알리는 알림의 제목이다. 본문은 도구 제목이다. */
    static final String APPROVAL_EXPIRED_TITLE = ConnectorActionSignals.APPROVAL_EXPIRED_TITLE;

    private final ConnectorActionDetails details;
    private final ConnectorActionApproval approval;
    private final ConnectorActionLifecycle lifecycle;
    private final ConnectorActionRepository actions;
    private final ConnectorFinancialApproval financialApproval;
    private final ControlPlaneApprovals controlPlane;
    private final ConnectorActionSignals signals;
    private final ConnectorApprovalBrowser approvalBrowser;
    private final OfferApprovals offerApprovals;
    private final EvaluationSpendGuard spendGuard;


    // 생성자를 직접 쓴다. TransactionTemplate 은 transaction manager 로 여기서 만들고, Clock 은 빈으로 받는다. 검사가 시계를 고정해도 이 서비스가 같은 시계를 본다.
    @Autowired
    public ConnectorActionService(
        ConnectorActionRepository actions,
        ConnectorActionExecutionRepository contents,
        ConnectorToolGrantRepository grants,
        ConnectorConversationGrantRepository conversationGrants,
        ConversationRepository conversationRows,
        AgentRepository agents,
        ConnectorConnectionRepository connections,
        ConnectorBindingRepository bindings,
        AppUserRepository users,
        ConnectorCatalogCache catalog,
        HermesConnectorClient connector,
        LiveProperties<DelegationProperties> delegation,
        ApplicationEventPublisher events,
        NotificationService notifications,
        ConversationNotices conversations,
        DecisionFeedbackRecorder feedback,
        ConnectorActionBodies bodies,
        ConnectorFinancialApproval financialApproval,
        ControlPlaneApprovals controlPlane,
        ConnectorApprovalBrowser approvalBrowser,
        BrowserApprovalWake browserWake,
        PlatformTransactionManager transactionManager,
        Clock clock,
        ConnectorWorkLogs workLogs,
        StoppedSubtaskActions stoppedSubtasks,
        OfferApprovals offerApprovals,
        PurchasePaymentExecutions finalPayments) {
        this.actions = actions;
        this.offerApprovals = offerApprovals;
        this.approvalBrowser = approvalBrowser;
        this.financialApproval = financialApproval;
        this.controlPlane = controlPlane;
        this.spendGuard = new EvaluationSpendGuard(users);
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);
        this.details = new ConnectorActionDetails(actions, catalog, clock, connections, browserWake);
        this.signals = new ConnectorActionSignals(events, notifications, conversations);
        this.approval = new ConnectorActionApproval(
            actions,
            grants,
            connections,
            bindings,
            users,
            connector,
            delegation,
            feedback,
            details,
            signals,
            transactions,
            bodies,
            clock,
            workLogs,
            stoppedSubtasks);
        this.lifecycle = new ConnectorActionLifecycle(
            actions, contents, users, grants, conversationGrants, conversationRows, agents, details, signals, transactions, bodies, clock, workLogs, finalPayments);
    }


    /**
     * 그 대화의 승인 줄이다. 답을 기다리는 줄 전부와 끝난 줄 가운데 최근 20개를 만든 순으로 준다. 브라우저 차례를 기다리거나 너무 오래 기다려 포기한 승인은
     * {@code browserQueue} 를 붙인다.
     *
     * @param conversationId 주인인 것을 이미 확인한 대화의 번호
     */
    @Transactional(readOnly = true)
    public List<ConnectorActionView> listForConversation(CurrentUser user, Long conversationId) {
        var cardApprovals = offerApprovals.startedActions(user.id(), conversationId);
        return details.listForConversation(user, conversationId).stream()
            .filter(action -> !cardApprovals.contains(action.actionId())
                || action.status() != ActionStatus.EXECUTING && action.status() != ActionStatus.WAITING)
            // 브라우저 차례를 기다리거나 포기한 승인은 카드가 그 글을 보이도록 붙인다(browser-lock 스펙 REQ11)
            .map(action -> action.status() == ActionStatus.WAITING || action.status() == ActionStatus.PENDING
                ? action.withBrowserQueue(approvalBrowser.queue(user.id(), action.actionId()).orElse(null)) : action)
            .toList();
    }


    /**
     * 대화마다 승인 줄의 결과를 전한 가장 늦은 시각이다. 전한 줄이 없는 대화는 빠진다. 먼저 알리기가 할 일에 연결한 대화의 결과
     * 도착을 볼 때 읽는다.
     *
     * <p>실행한 줄({@code SUCCEEDED}, {@code FAILED}, {@code UNKNOWN})만 센다. 거절하거나 만료한 줄도 알림 줄을 남기며 전한 시각을
     * 적지만, 승인한 동작의 결과가 아니다.
     *
     * <p>대화마다 읽지 않고 집계 한 번으로 읽는다. 번호가 비면 읽지 않는다.
     */
    @Transactional(readOnly = true)
    public Map<Long, Instant> lastResultDeliveredAt(Collection<Long> conversationIds) {
        return details.lastResultDeliveredAt(conversationIds);
    }


    /**
     * 그 사용자의 답을 기다리는 승인 줄을 만든 순으로 준다. 먼저 알리기의 판정이 읽는다.
     *
     * <p>사람에게 보일 이름은 승인 카드와 같은 규칙이다. 커넥터마다 카탈로그를 한 번만 읽는다. 인자와 결과 글은 담지 않는다.
     */
    @Transactional(readOnly = true)
    public List<PendingApproval> pendingApprovalsOf(CurrentUser user) {
        return details.pendingApprovalsOf(user);
    }


    /** 그 대화에서 결과를 아직 전하지 않은 승인 줄이다. 실행을 보낸 뒤 끝난 것만이고 만든 순이다. */
    @Transactional(readOnly = true)
    public List<ConnectorActionResult> undeliveredResults(Long conversationId) {
        return details.undeliveredResults(conversationId);
    }


    /**
     * 그 대화와 그 사용자의 실행한 승인 줄을 번호의 순서로 다시 읽는다. 결과를 다시 전달할 때 쓴다(ADR-075).
     *
     * <p>전했는지는 보지 않는다. 없거나 남의 줄이거나 실행을 보내지 않고 끝난 줄은 뺀다. 실행을 다시 보내지 않는다.
     */
    @Transactional(readOnly = true)
    public List<ConnectorActionResult> resultsFor(Long conversationId, Long userId, List<UUID> actionIds) {
        return details.resultsFor(conversationId, userId, actionIds);
    }


    /**
     * 그 줄이 승인을 기다리는 상태를 벗어났으면 그 줄이 만든 「승인을 기다리는 요청」 알림을 읽음으로 표시한다. 대화 화면에서
     * 승인하거나 거절했을 때, 기한이 지났을 때, 실행이 끝났을 때 「지금 볼 것」 의 점과 「알림」 탭에 지난 요청이 남지 않게 한다.
     *
     * <p>알림은 줄의 공개 식별자로 특정한다. 같은 대화의 다른 줄이나 이 줄을 처리하는 동안 새로 생긴 줄의 알림은 그대로다.
     * 알림 저장이 실패하면 예외가 나간다. 부르는 쪽이 줄은 이미 커밋됐음을 알고 로그만 남긴다.
     */
    @Transactional
    public void resolveApprovalRequested(UUID actionId) {
        details.leftPending(actionId).ifPresent(signals::resolveRequested);
    }


    /** 그 대화에서 알림 줄만 남길 줄이다. 실행하지 않고 끝났고 아직 전하지 않은 것이다. */
    @Transactional(readOnly = true)
    public List<ConnectorActionResult> undeliveredClosures(Long conversationId) {
        return details.undeliveredClosures(conversationId);
    }


    /**
     * 대화에 전했다고 적는다. 이미 전한 줄은 건드리지 않는다. 부르는 쪽의 트랜잭션에 함께 묶인다.
     *
     * @return 적은 줄 수. 이미 전한 줄은 세지 않는다
     */
    @Transactional
    public int markDelivered(List<UUID> actionIds, Instant now) {
        return details.markDelivered(actionIds, now);
    }


    /**
     * 그 줄을 전하는 일을 이 호출이 맡았는가. 먼저 적은 쪽만 참을 받는다.
     *
     * <p>같은 줄의 사건이 겹쳐 와도 알림 줄을 한 번만 남기게 한다.
     */
    @Transactional
    public boolean claimDelivery(UUID actionId, Instant now) {
        return details.claimDelivery(actionId, now);
    }


    /** 실행한 결과를 아직 전하지 않은 대화들이다. 기동할 때 훑는다. */
    @Transactional(readOnly = true)
    public List<Long> conversationsWithUndelivered() {
        return details.conversationsWithUndelivered();
    }


    /**
     * 승인하고 저장한 인자로 한 번 실행한다.
     *
     * <p>실행 호출은 트랜잭션 밖에서 한다. 최대 한 분 넘게 걸려 그동안 DB 연결을 쥐지 않는다. 이 메서드에
     * {@code @Transactional} 을 붙이지 않는다. 붙이면 실행 호출이 트랜잭션 안으로 들어가고, {@code EXECUTING} 이
     * 커밋되기 전에 실행이 나간다.
     *
     * <p>요청이 왔을 때 이미 {@code PENDING} 이 아니던 줄은 {@code CONNECTOR_ACTION_NOT_PENDING} 이다. 승인은
     * 받았으나 실행할 수 없어 여기서 끝낸 줄(기다리는 시간이 지남, 연결이 준비되지 않음, 정책이 바뀜)은 오류가 아니라
     * 끝난 줄을 그대로 돌려준다. 부른 쪽이 「이미 처리됐다」 와 「승인했지만 실행하지 않았다」 를 구분한다.
     *
     * @param grant 옛 클라이언트에서 보낼 수 있는 허락 기간이다. 값이 있으면 거절한다
     */
    public ConnectorActionView approve(CurrentUser user, UUID actionId, GrantPeriod grant) {
        return approve(user, actionId, grant, false);
    }


    /**
     * 승인 요청을 받아 기존 카드를 실행한다. 실행 규칙은 {@link #approve(CurrentUser, UUID, GrantPeriod)} 와 같다.
     *
     * <p>저장 위험도가 {@code FINANCIAL} 이나 {@code PURCHASE} 인 줄은 금융 승인으로 보낸다(ADR-20261013 / financial-order-opening). 남의 줄은 입력을 보기 전에
     * 없는 줄과 같은 응답이다. 입력 오류를 먼저 내면 그 줄이 있다는 단서가 된다. 금융 줄은 상시 허락도 대화 허락도 받지 않는다. 평가 전용 사용자의 금융 줄은 브라우저를 켜기 전에 거절한다(evaluation-user-access 설계).
     *
     * @param conversationGrant 옛 클라이언트의 대화 허락 요청이다. 참이면 거절한다
     */
    public ConnectorActionView approve(CurrentUser user, UUID actionId, GrantPeriod grant, boolean conversationGrant) {
        var stored = actions.findByPublicId(actionId);
        if (stored.filter(action -> ConnectorManifests.RETIRING.equals(action.connectorId())).isPresent()) {
            throw ConnectorActionDetails.notFound();
        }
        // Control Plane 동작의 줄(예약 작업 지우기 등)은 커넥터 실행이 아니다. 허락을 받지 않고 그 동작을 한 번 한다.
        if (stored.isPresent() && ControlPlaneActions.owns(stored.get())) {
            if (!user.id().equals(stored.get().userId())) {
                throw ConnectorActionDetails.notFound();
            }
            if (grant != null || conversationGrant) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "control plane actions take no grant");
            }
            return controlPlane.approve(user, actionId);
        }
        if (stored.isPresent() && ConnectorFinancialIntake.owns(stored.get()) && user.id().equals(stored.get().userId())) {
            spendGuard.requireHuman(user.id());
            if (stored.get().risk() == ToolRisk.PURCHASE) {
                var refused = financialApproval.checkPurchaseOrigin(stored.get());
                if (refused.isPresent()) {
                    return refused.get();
                }
            }
        }
        // 「내 브라우저」 를 쓰는 줄이면 승인 트랜잭션 전에 켜고 브라우저 차례 줄에 선다. 차례가 아니면 줄 그대로 기다림을 알린다 (docs/features/browser/browser-lock/design.md 의 「승인한 실행의 줄 서기」)
        if (approvalBrowser.require(user, actionId) && grant == null && !conversationGrant) {
            return approvalBrowser.approveInTurn(user, actionId, () -> approveNow(user, actionId, stored, null, false));
        }
        return approveNow(user, actionId, stored, grant, conversationGrant);
    }


    private ConnectorActionView approveNow(CurrentUser user, UUID actionId, Optional<ConnectorAction> stored, GrantPeriod grant,
        boolean conversationGrant) {
        // 구매 줄(PURCHASE)도 같은 금융 승인으로 보낸다(ADR-20261113 / purchase-checkout). 허락을 받지 않는다.
        if (stored.isPresent() && ConnectorFinancialIntake.owns(stored.get())) {
            if (!user.id().equals(stored.get().userId())) {
                throw ConnectorActionDetails.notFound();
            }
            if (grant != null || conversationGrant) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "financial actions take no grant");
            }
            return financialApproval.approve(user, actionId);
        }
        return approval.approve(user, actionId, grant, conversationGrant);
    }


    /** 승인 줄을 거절한다. 실행하지 않는다. */
    public ConnectorActionView reject(CurrentUser user, UUID actionId) {
        return approval.reject(user, actionId);
    }


    /** 결과를 모르는 줄을 주인이 확인했다고 적는다. 상태와 안전 규칙은 바꾸지 않고 기다림 셈에서만 빠진다. */
    public ConnectorActionView acknowledge(CurrentUser user, UUID actionId) {
        return approval.acknowledge(user, actionId);
    }


    /** 평가 준비 동작으로 기다리는 승인 줄을 실행하지 못한 승인으로 닫는다. 평가 실행기만 부른다. 거절은 {@link #acknowledge} 와 같은 오류 코드다. */
    public ConnectorActionView closeUnexecutedForEvaluation(CurrentUser user, UUID actionId) {
        return approval.closeUnexecutedForEvaluation(user, actionId);
    }


    /**
     * 내 상시 허락 가운데 유효한 것이다.
     *
     * <p>지금 선언이 상시 허락을 닫은 도구의 줄은 내지 않는다(ADR-065). 판정이 그 줄을 보지 않아 효력이 없다.
     * 그런 줄은 {@link #revokeClosedGrants} 가 곧 거둔다. 카탈로그를 읽지 못했으면 낸다.
     */
    @Transactional(readOnly = true)
    public List<ConnectorGrantView> grants(CurrentUser user) {
        return lifecycle.grants(user);
    }


    /**
     * 지금 선언이 상시 허락을 닫은 도구의 유효한 허락 줄을 거둔다(ADR-065).
     *
     * <p>판정이 그 줄을 보지 않아 효력은 이미 없다. 그래도 줄이 남으면 사용자는 목록에서 못 보는 줄을 거둘 수 없고,
     * 선언이 상시 허락을 다시 열 때 그 줄이 조용히 되살아난다. 선언이 닫혀 있는 동안 거둬 둔다.
     * 카탈로그를 읽지 못한 커넥터는 닫았는지 알 수 없어 건드리지 않는다. 카탈로그에서 빠졌거나 도구 선언이 없는
     * 줄도 건드리지 않는다. 닫는 선언을 읽은 줄만 거둔다.
     *
     * <p>카탈로그 읽기는 트랜잭션 밖에서 하고 거두는 갱신만 트랜잭션에 넣는다.
     *
     * @return 거둔 건수
     */
    public int revokeClosedGrants(Instant now) {
        return lifecycle.revokeClosedGrants(now);
    }


    /**
     * 지금 선언이 대화 허락을 닫은 도구의 유효한 대화 허락 줄을 거둔다(ADR-20261012 / conversation-grant). 규칙은
     * {@link #revokeClosedGrants} 와 같다.
     *
     * @return 거둔 건수
     */
    public int revokeClosedConversationGrants(Instant now) {
        return lifecycle.revokeClosedConversationGrants(now);
    }


    /**
     * 그 대화에서 계속 허용 중인 도구다. 지금 선언이 대화 허락을 닫은 도구는 내지 않는다.
     *
     * @param conversationId 주인인 것을 이미 확인한 대화의 번호
     */
    @Transactional(readOnly = true)
    public List<ConnectorConversationGrantView> conversationGrants(CurrentUser user, Long conversationId) {
        return lifecycle.conversationGrants(user, conversationId);
    }


    /**
     * 승인 줄마다 대화의 에이전트와 다른 요청 에이전트의 이름표다. 대화의 에이전트가 만든 줄은 빠진다.
     *
     * @param conversationId 주인인 것을 이미 확인한 대화의 번호
     */
    @Transactional(readOnly = true)
    public Map<UUID, AgentLabel> requestersOf(CurrentUser user, Long conversationId, Collection<UUID> actionIds) {
        return lifecycle.requestersOf(user, conversationId, actionIds);
    }


    /** 대화 허락을 거둔다. 남의 허락과 다른 대화의 허락은 없는 것과 같은 응답이다. */
    @Transactional
    public void revokeConversationGrant(CurrentUser user, Long conversationId, Long grantId) {
        lifecycle.revokeConversationGrant(user, conversationId, grantId);
    }


    /** 허락을 거둔다. 남의 허락은 없는 것과 같은 응답이다. 있는지를 알리지 않는다. */
    @Transactional
    public void revokeGrant(CurrentUser user, Long grantId) {
        lifecycle.revokeGrant(user, grantId);
    }


    /**
     * {@code now} 에 기다리는 시간이 지난 승인 줄을 만료로 바꾼다. 한 줄이 실패해도 나머지를 계속한다.
     *
     * <p>만료와 그 알림은 한 트랜잭션이다. 알림의 도구 제목을 얻으려 카탈로그를 읽는데, 행을 잠근 트랜잭션 안에서
     * 읽지 않으려고 만료할 줄의 커넥터마다 한 번씩 먼저 읽어 둔다. 대화 없는 줄은 알림을 남기지 않으므로 그 커넥터는
     * 읽지 않는다.
     *
     * @return 만료로 바꾼 건수
     */
    public int expire(Instant now) {
        return lifecycle.expire(now);
    }


    /**
     * 실행을 보낸 채 서버가 내려가 {@code EXECUTING} 으로 남은 줄을 결과를 모르는 것으로 바꾼다. 다시 실행하지 않는다.
     *
     * @return 바꾼 건수
     */
    public int markInterrupted(Instant now) {
        return lifecycle.markInterrupted(now);
    }


    /**
     * 오래 남은 {@code EXECUTING} 줄을 끝낸다. 미소비 금융 실행은 실패, 나머지는 결과 불명이다. 다시 실행하지 않는다.
     *
     * <p>실행은 끝났는데 결과를 적는 저장이 실패하면 줄이 이 상태로 남고, 그 연결의 해제와 다시 등록이 다음 기동까지
     * 막힌다. 결과를 적는 쪽은 {@code EXECUTING} 이 아닌 줄을 건드리지 않으므로 늦게 온 결과와 겹쳐도 안전하다.
     *
     * @param before 이 시각보다 먼저 승인한 줄만 바꾼다. 실행의 시간 제한보다 넉넉히 앞선 시각을 준다
     * @return 바꾼 건수
     */
    public int markStale(Instant before, Instant now) {
        return lifecycle.markStale(before, now);
    }


    /**
     * 그 연결의 답을 기다리는 줄을 모두 거절하고 유효한 상시 허락을 거둔다. 연결을 해제하거나 값을 다시 등록하는
     * 트랜잭션 안에서 부른다.
     *
     * <p>다른 계정으로 바꾼 뒤 앞선 계정에 한 승인이 실행되지 않게 한다. 사건은 그 트랜잭션이 커밋한 뒤에 낸다.
     *
     * <p>승인해 실행을 보낸 줄이 있으면 {@code CONNECTOR_ACTION_EXECUTING} 으로 거절한다. 실행은 트랜잭션 밖에서
     * 돌고 그때의 계정 값을 읽으므로, 그 사이 값을 바꾸면 앞선 계정에 한 승인이 새 계정으로 실행된다. 부르는 쪽이
     * 사용자 행을 잠근 채 부르고 승인도 같은 행을 먼저 잠그므로, 여기서 본 뒤에 새로 {@code EXECUTING} 이 되는 줄은
     * 없다. 외부에 무엇을 반영하기 전에 부른다.
     */
    @Override
    public void rejectPendingFor(ConnectorConnection connection, Instant now) {
        lifecycle.rejectPendingFor(connection, now);
    }


    /**
     * 맡긴 일 카드 하나의 기다리는 승인 줄을 거절로 닫는다. 부르는 쪽이 트랜잭션을 연다. 조건과 답은
     * {@link ConnectorActionLifecycle#refusePendingOfTask} 가 갖는다.
     */
    public int refusePendingOfTask(Long userId, Collection<UUID> actionIds, boolean refuseIfExecuting, Instant now) {
        return lifecycle.refusePendingOfTask(userId, actionIds, refuseIfExecuting, now);
    }


    /**
     * 표준 플러그인 연결 확인이 받은 도구 목록에서 읽기 표시가 없는 도구의 상시 허락을 거둔다. 연결 확인의 트랜잭션 안에서 부른다.
     * 거두는 조건은 {@link ConnectorActionLifecycle#revokeUnmarkedGrants} 가 갖는다.
     */
    @Override
    public void revokeUnmarkedGrants(ConnectorConnection connection, ListedTools listed, Instant now) {
        lifecycle.revokeUnmarkedGrants(connection, listed, now);
    }


    /**
     * 그 에이전트에서 연결을 뗄 때 그 에이전트의 실행이 판정한 줄만 거절한다. 트랜잭션 안에서 부른다.
     *
     * <p>상시 허락은 건드리지 않는다. 허락은 사용자와 커넥터에 묶여 같은 연결을 붙인 다른 에이전트에도 걸린다.
     * {@code EXECUTING} 이 남은 줄이 있으면 {@code CONNECTOR_ACTION_EXECUTING} 으로 거절한다. 실행이 그 profile 의 값으로
     * 돌고 있어 그 사이 떼면 결과를 알 수 없다. 부르는 쪽이 사용자 행을 잠근 채 부르고 승인도 같은 행을 먼저 잠그므로
     * 줄을 따로 잠그지 않는다.
     */
    @Override
    public void rejectPendingFor(ConnectorConnection connection, Long agentId, Instant now) {
        lifecycle.rejectPendingFor(connection, agentId, now);
    }
}
