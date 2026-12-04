package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.action.application.StoppedSubtaskActions;
import com.bifos.assistant.connector.action.application.ConnectorWorkLogs;
import com.bifos.assistant.connector.connection.application.ConnectorToolPolicies;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.connector.action.application.ConnectorActionDetails;
import com.bifos.assistant.connector.action.application.ConnectorActionSignals;
import static com.bifos.assistant.connector.action.application.ConnectorActionDetails.conversationGrantable;
import static com.bifos.assistant.connector.action.application.ConnectorActionDetails.grantable;
import static com.bifos.assistant.connector.action.application.ConnectorActionDetails.hiddenArgs;

import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision.CheckBoundary;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.GrantPeriod;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorConversationGrantRepository;
import com.bifos.assistant.connector.action.infra.ConnectorToolGrantRepository;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.hermes.application.port.ConnectorExecutionUnknown;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorUnknownDetail;
import com.bifos.assistant.hermes.application.dto.ConnectorUnknownErrors;
import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionTemplate;

/** 승인의 두 트랜잭션과 그 사이 실행, 승인 직전 정책 확인을 맡는다. */
@Slf4j
class ConnectorActionApproval {
    private static final String NOT_PENDING_MESSAGE = "this connector action is not waiting for approval";

    /** 대화 허락의 상한이다. 오래 이어지는 대화에서 사용자가 잊은 허락이 남지 않게 한다(ADR-20261012 / conversation-grant). */
    static final Duration CONVERSATION_GRANT_TTL = Duration.ofHours(24);

    private final ConnectorActionRepository actions;
    private final ConnectorToolGrantRepository grants;
    private final ConnectorConversationGrantRepository conversationGrants;
    private final ConnectorConnectionRepository connections;
    private final ConnectorBindingRepository bindings;
    private final AppUserRepository users;
    private final HermesConnectorClient connector;
    private final LiveProperties<DelegationProperties> delegation;
    private final DecisionFeedbackRecorder feedback;
    private final ConnectorActionDetails details;
    private final ConnectorActionSignals signals;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final ConnectorActionBodies bodies;
    private final ServiceTimeProperties serviceTime;
    private final ConnectorWorkLogs workLogs;
    private final StoppedSubtaskActions stoppedSubtasks;


    ConnectorActionApproval(
        ConnectorActionRepository actions,
        ConnectorToolGrantRepository grants,
        ConnectorConversationGrantRepository conversationGrants,
        ConnectorConnectionRepository connections,
        ConnectorBindingRepository bindings,
        AppUserRepository users,
        HermesConnectorClient connector,
        LiveProperties<DelegationProperties> delegation,
        DecisionFeedbackRecorder feedback,
        ConnectorActionDetails details,
        ConnectorActionSignals signals,
        TransactionTemplate transactions,
        ConnectorActionBodies bodies,
        Clock clock,
        ServiceTimeProperties serviceTime,
        ConnectorWorkLogs workLogs,
        StoppedSubtaskActions stoppedSubtasks) {
        this.workLogs = workLogs;
        this.stoppedSubtasks = stoppedSubtasks;
        this.actions = actions;
        this.grants = grants;
        this.conversationGrants = conversationGrants;
        this.connections = connections;
        this.bindings = bindings;
        this.users = users;
        this.connector = connector;
        this.delegation = delegation;
        this.feedback = feedback;
        this.details = details;
        this.signals = signals;
        this.transactions = transactions;
        this.clock = clock;
        this.bodies = bodies;
        this.serviceTime = serviceTime;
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
     * @param grant 승인하면서 그 도구에 줄 상시 허락의 기간. 주지 않으면 null
     * @param conversationGrant 승인하면서 그 도구를 그 대화에서 계속 허용하는가. {@code grant} 와 함께 줄 수 없다
     */
    ConnectorActionView approve(CurrentUser user, UUID actionId, GrantPeriod grant, boolean conversationGrant) {
        if (grant != null && conversationGrant) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "choose either a standing or a conversation grant");
        }
        Approval approval = transactions.execute(status -> beginApproval(user, actionId, grant, conversationGrant));
        // 사용자가 승인했다. 그 뒤 실행하지 못하고 끝난 줄도 사용자의 반응은 승인이다.
        feedback.record(actionFeedback(approval.action(), FeedbackEventType.APPROVED, FeedbackActor.USER)
            .reason(grant != null ? "WITH_GRANT" : conversationGrant ? "WITH_CONVERSATION_GRANT" : null));
        if (approval.profile() == null) {
            // 실행하지 않고 끝낸 줄이다. 그 상태를 커밋한 뒤에 알린다.
            signals.publish(approval.action());
            return details.view(approval.action());
        }
        ConnectorAction waiting = approval.action();
        CallResult result = null;
        ConnectorUnknownDetail unknown = null;
        try {
            result = connector.execute(
                approval.profile(), waiting.connectorId(), waiting.hermesTool(), waiting.executableArgs().orElseThrow());
        } catch (ConnectorExecutionUnknown ex) {
            log.warn("승인한 호출의 실행 결과를 알 수 없다 actionId={}", actionId);
            // 형식만이 아니라 그 커넥터 manifest 의 outcome_unknown 선언과도 대조한다. 카탈로그를 읽지 못하면 싣지 않는다.
            unknown = ex.detail()
                .flatMap(received -> details.readManifest(waiting.connectorId())
                    .flatMap(manifest -> manifest.unknownErrors().admit(received)))
                .orElse(null);
        } catch (RuntimeException ex) {
            // 실행됐는지 알 수 없는 것으로 둔다. 예외 메시지에는 원격 응답이 섞일 수 있어 종류만 남긴다.
            log.warn(
                "승인한 호출의 실행이 예외로 끝났다 actionId={} kind={}",
                actionId,
                ex.getClass().getSimpleName());
        }
        CallResult executed = admitUpstream(waiting.connectorId(), result);
        ConnectorUnknownDetail unknownDetail = unknown;
        ConnectorAction finished = transactions.execute(status -> record(actionId, executed, unknownDetail));
        signals.publish(finished);
        if (executed != null && Boolean.FALSE.equals(executed.readOnly())) {
            dropReadOnlyClosed(finished);
        }
        return details.view(finished);
    }


    private CallResult admitUpstream(String connectorId, CallResult result) {
        if (result == null || result.detail() == null || result.detail().upstream() == null) {
            return result;
        }
        var declared = details.readManifest(connectorId).map(ConnectorManifest::unknownErrors)
            .orElse(ConnectorUnknownErrors.NONE);
        return declared.admitUpstream(result);
    }


    /** 승인 줄을 거절한다. 실행하지 않는다. */
    ConnectorActionView reject(CurrentUser user, UUID actionId) {
        ConnectorAction rejected = transactions.execute(status -> {
            ConnectorAction action = requirePending(user, actionId);
            action.reject(now());
            return actions.save(action);
        });
        feedback.record(actionFeedback(rejected, FeedbackEventType.REJECTED, FeedbackActor.USER));
        signals.publish(rejected);
        return details.view(rejected);
    }


    /**
     * 결과를 모르는 줄을 주인이 확인했다고 적는다(docs/features/connectors/connector-policy/spec.md 의 REQ2, REQ5). 상태는 {@code UNKNOWN} 그대로라 그 상태로
     * 줄을 고르는 같은 의도 차단과 재시도 식별자 판정은 바뀌지 않는다. 이미 확인한 줄은 처음 시각을 둔다.
     */
    ConnectorActionView acknowledge(CurrentUser user, UUID actionId) {
        ConnectorAction acknowledged = transactions.execute(status -> {
            ConnectorAction action = actions.findByPublicIdForUpdate(actionId)
                .filter(found -> found.userId().equals(user.id()))
                .orElseThrow(ConnectorActionDetails::notFound);
            if (action.status() != ActionStatus.UNKNOWN) {
                throw notPending();
            }
            actions.acknowledge(action.id(), now());
            return actions.findById(action.id()).orElseThrow(ConnectorActionDetails::notFound);
        });
        signals.publish(acknowledged);
        return details.view(acknowledged);
    }


    /**
     * 줄을 잠그고 승인할 수 있는지 본 뒤 {@code EXECUTING} 으로 바꾼다. 트랜잭션 안에서만 부른다.
     *
     * <p>기다리는 시간이 지났거나, 연결이 준비되지 않았거나, 판정한 실행의 에이전트에서 그 연결을 떼었거나, 지금 정책으로는
     * 실행할 수 없는 줄은 실행하지 않고 끝낸다. 실행은 그 줄의 에이전트에 붙은 바인딩의 profile 에서 한다(ADR-083). 그 상태를 커밋해야 하므로 예외로 알리지 않고 profile 없는 결과로 돌려준다. 정책은 요청을 만들 때가
     * 아니라 지금 것으로 다시 본다. 그 사이 운영자가 도구를 선언에서 뺐거나 위험도를 올렸을 수 있다.
     */
    private Approval beginApproval(CurrentUser user, UUID actionId, GrantPeriod grant, boolean conversationGrant) {
        Instant now = now();
        // 연결을 다시 등록하거나 해제하는 쪽과 같은 순서로 잠근다. 사용자 행이 먼저이고 승인 줄이 다음이다.
        // 그쪽이 값을 바꾸는 동안에는 여기서 기다리고, 그쪽이 커밋한 뒤에는 이 줄이 이미 PENDING 이 아니다.
        users.findByIdForUpdate(user.id()).orElseThrow(ConnectorActionDetails::notFound);
        ConnectorAction action = requirePending(user, actionId);
        if (stoppedSubtasks.stopped(action)) {
            // 그만둔 하위 작업의 승인이 남았다. 실행하지 않고 끝낸다(multi-task-card 설계 「그만두기」)
            action.refuse(ConnectorAction.TASK_STOPPED, now);
            return Approval.refused(actions.save(action));
        }
        if (!action.expiresAt().isAfter(now)) {
            action.expire(now);
            ConnectorAction saved = actions.save(action);
            signals.notifyExpired(saved, details.readManifest(saved.connectorId()));
            return Approval.refused(saved);
        }
        Optional<ConnectorManifest> manifest = details.readManifest(action.connectorId());
        // 표준 플러그인 연결의 읽기 표시다. 사용자 행을 잠근 뒤에 읽어 연결 확인이 바꾸는 표시와 엇갈리지 않는다.
        boolean readOnlyMarked = details.readOnlyMarked(action, manifest);
        if (action.executableArgs().isEmpty()) {
            action.refuse(ConnectorAction.NOT_EXECUTABLE, now);
            return Approval.refused(actions.save(action));
        }
        // 승인 줄이 `hiddenArgs` 로 낸 것과 같은 조건이다. 사람이 다 읽지 못한 인자로는 실행하지 않는다. 기간을 실은
        // 승인도 같으므로 허락을 볼 것보다 먼저 본다.
        if (hiddenArgs(manifest, action)) {
            action.refuse(ConnectorAction.HIDDEN_ARGS, now);
            return Approval.refused(actions.save(action));
        }
        // 승인 줄이 `grantAllowed` 로 낸 것과 같은 조건이다. 카탈로그를 읽지 못했으면 허락을 줄 수 없다.
        if (grant != null && !(action.grantAllowed() && grantable(manifest, action, readOnlyMarked))) {
            throw grantNotAllowed();
        }
        // 승인 줄이 `conversationGrantAllowed` 로 낸 것과 같은 조건이다. 밖으로 나가는 도구는 대화 허락도 받지 않는다.
        if (conversationGrant && !(action.conversationGrantAllowed() && conversationGrantable(manifest, action))) {
            throw grantNotAllowed();
        }
        // 붙이고 떼는 쪽도 사용자 행을 먼저 잠그므로 여기서 본 바인딩은 커밋할 때까지 떼어지지 않는다.
        Optional<ConnectorBinding> binding = connections
            .findByUserIdAndConnectorId(action.userId(), action.connectorId())
            .flatMap(found -> bindings.findByAgentIdAndConnectionId(action.agentId(), found.id()));
        Optional<ToolPolicyDecision> decision = binding.flatMap(
            found -> manifest.map(declared -> redecide(found, declared, action, readOnlyMarked)));
        if (decision.isEmpty() || decision.get().decision() == ActionDecision.DENIED) {
            action.refuse(ConnectorAction.NOT_EXECUTABLE, now);
            return Approval.refused(actions.save(action));
        }
        if (grant != null) {
            // 지금 정책으로 다시 본다. 요청을 만든 뒤 늘 승인을 받는 도구로 바뀌었거나 선언이 상시 허락을 닫았으면
            // 허락을 주지 않는다.
            if (decision.get().approval() != ToolApproval.REQUIRED || !grantable(manifest, action, readOnlyMarked)) {
                throw grantNotAllowed();
            }
            action.grantTool(grant.expiresAt(now, serviceTime.zone()));
        }
        if (conversationGrant) {
            // 상시 허락과 같이 지금 정책으로 다시 본다. 그 사이 선언이 밖으로 나가는 도구로 바뀌었으면 주지 않는다.
            if (decision.get().approval() != ToolApproval.REQUIRED || !conversationGrantable(manifest, action)) {
                throw grantNotAllowed();
            }
            // 같은 도구의 앞선 허락은 거두고 새 줄 하나만 남긴다. 기다리던 카드 둘을 모두 허락과 함께 승인해도 유효한 줄이 하나다.
            conversationGrants.revokeAllOfTool(
                action.userId(), action.conversationId(), action.agentId(), action.connectorId(), action.toolName(), now);
            action.grantConversation(now.plus(CONVERSATION_GRANT_TTL));
        }
        // 실행하지 않고 끝나는 갈래를 모두 지난 뒤 실행 직전에 작업 기록을 쓴다. 실패하면 승인 전체가 되돌려지고 카드는 기다리는 채로 남는다.
        workLogs.recordApproved(action, manifest.flatMap(value -> ConnectorToolPolicies.find(value, action.toolName())));
        action.beginExecution(now);
        return new Approval(actions.save(action), binding.get().agent().hermesProfile());
    }


    /**
     * 상시 허락은 없는 것으로 두고 지금 정책으로 다시 판정한다. 허락이 있어 통과하는 호출은 승인 줄이 되지 않는다.
     *
     * <p>연결 상태는 판정과 같은 규칙이다. 연결과 바인딩이 모두 {@code READY} 가 아니면 준비되지 않은 연결로 판정해 막는다.
     *
     * <p>살펴보기의 경계는 보지 않는다. 읽기 경계의 살펴보기는 승인 줄을 만들지 않고, 쓰기 도구를 허용한 살펴보기(ADR-082)의 승인
     * 줄은 사람이 승인한 것이라 보통 실행의 줄과 같게 판정한다.
     */
    private static ToolPolicyDecision redecide(
        ConnectorBinding binding, ConnectorManifest manifest, ConnectorAction action, boolean readOnlyMarked) {
        return ToolPolicyDecision.decide(
            ConnectorPolicyService.usableStatus(binding.connection(), binding),
            ConnectorPolicyService.ownServerTool(manifest, action.hermesTool()),
            ConnectorToolPolicies.decisionSchema(manifest),
            ConnectorToolPolicies.find(manifest, action.toolName()),
            false,
            false,
            readOnlyMarked,
            action.executableArgs().orElseThrow().getBytes(StandardCharsets.UTF_8).length,
            CheckBoundary.NOT_CHECK);
    }


    /**
     * 승인 실행이 읽기 표시를 거둔 도구의 표시와 상시 허락을 거둔다. 실행 결과는 이미 기록하고 알렸으므로 실패해도 결과 전달을 막지 않는다.
     *
     * <p>닫히는 쪽으로 두 번 본다. 먼저 사용자 행을 잠그고 표시와 허락을 함께 거둔다. 그것이 실패하면 사용자 행을 잠그지 않는 새
     * 트랜잭션에서 그 도구의 상시 허락만 거둔다. 판정은 허락과 표시가 함께 있어야 묻지 않고 지나므로, 허락만 거둬도 다음 호출은 승인을
     * 받는다. 둘 다 실패하면 다음 연결 확인이 거둘 때까지 허락이 남는다. 그 위험은 경고 로그로 남긴다.
     */
    private void dropReadOnlyClosed(ConnectorAction finished) {
        try {
            transactions.executeWithoutResult(status -> dropReadOnly(finished));
            return;
        } catch (RuntimeException ex) {
            log.warn("승인 실행 뒤 읽기 표시를 거두지 못해 상시 허락만 다시 거둔다 actionId={} kind={}",
                finished.publicId(), ex.getClass().getSimpleName());
        }
        try {
            transactions.executeWithoutResult(status -> revokeToolGrants(finished, now()));
        } catch (RuntimeException ex) {
            log.error("승인 실행 뒤 상시 허락을 거두지 못했다. 다음 연결 확인까지 남는다 actionId={} kind={}",
                finished.publicId(), ex.getClass().getSimpleName());
        }
    }


    /** 그 줄의 사용자와 커넥터, 도구의 유효한 상시 허락을 거둔다. 트랜잭션 안에서만 부른다. */
    private void revokeToolGrants(ConnectorAction action, Instant now) {
        grants.revokeAllOfTool(action.userId(), action.connectorId(), action.toolName(), now);
    }


    /**
     * 승인 실행이 받은 표시가 거짓인 도구의 읽기 표시와 상시 허락을 한 트랜잭션에서 거둔다(ADR-20261101 / plugin-without-assistant-json).
     * 트랜잭션 안에서만 부른다.
     *
     * <p>서버가 표시를 거두면 그 뒤 호출은 다시 매번 승인이다. 받은 도구 목록이 없는 연결(표준 플러그인이 아닌 연결)은 선언이 허락을
     * 정하므로 건드리지 않는다. 연결 확인과 같은 순서로 사용자 행을 먼저 잠근다.
     */
    private void dropReadOnly(ConnectorAction action) {
        Instant now = now();
        users.findByIdForUpdate(action.userId()).orElseThrow(ConnectorActionDetails::notFound);
        connections.findByUserIdAndConnectorId(action.userId(), action.connectorId())
            .filter(connection -> connection.unmarkReadOnly(action.toolName()))
            .ifPresent(connection -> {
                connections.save(connection);
                revokeToolGrants(action, now);
            });
    }


    /**
     * 실행 결과를 줄에 적는다. 트랜잭션 안에서만 부른다.
     *
     * @param result 실행 결과. 실행됐는지 알 수 없으면 null
     * @param unknown 실행됐는지 알 수 없을 때 커넥터가 선언한 코드와 재시도 식별자. 없으면 null
     */
    private ConnectorAction record(UUID actionId, CallResult result, ConnectorUnknownDetail unknown) {
        Instant now = now();
        ConnectorAction action = actions.findByPublicIdForUpdate(actionId).orElseThrow(ConnectorActionDetails::notFound);
        if (action.status() != ActionStatus.EXECUTING) {
            // 실행하는 동안 기동 정리가 이 줄을 이미 끝냈다. 그 상태를 그대로 둔다.
            return action;
        }
        if (result == null || !result.ok()) {
            // 사용자가 본 실행이 끝나지 않았는데 뒤 호출이 묻지 않고 나가지 않게 함께 준 대화 허락을 거둔다.
            action.revokeConversationGrant(now);
        }
        workLogs.settleApproved(action, result == null ? WorkLogResult.UNKNOWN : result.ok() ? WorkLogResult.DONE : WorkLogResult.FAILED);
        if (result == null) {
            // 실행됐는지 모르는 줄은 성공도 실패도 아니라 판단 피드백 사건을 남기지 않는다.
            // 선언한 코드, 재시도 식별자와 외부 오류를 남긴다. 결과 turn 은 외부 오류를 감싸 전달한다.
            if (unknown == null) {
                action.unknown(now);
            } else {
                bodies.unknown(action, unknown.toStored(), now);
            }
        } else if (result.ok()) {
            bodies.succeed(action, clip(result.result().toString()), now);
            feedback.record(actionFeedback(action, FeedbackEventType.EXECUTION_SUCCEEDED, FeedbackActor.SYSTEM));
        } else {
            bodies.fail(
                action,
                result.error().word(),
                result.detail() == null ? null : result.detail().toStored(),
                now);
            feedback.record(actionFeedback(action, FeedbackEventType.EXECUTION_FAILED, FeedbackActor.SYSTEM)
                .reason(action.errorCode()));
        }
        return actions.save(action);
    }


    /**
     * 승인 줄의 판단 피드백 사건이다. 열쇠는 지금 화면의 {@code itemKey} 와 같고, 판은 인자 해시다. 인자와 결과 글은 담지 않는다.
     * 트랜잭션 안에서 부르면 커밋한 뒤에 남는다.
     */
    private FeedbackEntry actionFeedback(ConnectorAction action, FeedbackEventType type, FeedbackActor actor) {
        return FeedbackEntry.of(
            action.userId(), FeedbackSubjectType.CONNECTOR_ACTION, action.publicId(), type, actor, now())
            .conversation(action.conversationId())
            .originExecution(action.originExecutionId())
            .version(action.argsSha256());
    }


    /** 위임 답과 같은 상한으로 자른다. 상한 자리에서 대리 쌍이 나뉘면 그 앞에서 자른다. */
    private String clip(String text) {
        int max = delegation.current().outputMaxChars();
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max);
    }


    /** 줄을 잠그고 읽는다. 없는 줄과 남의 줄은 같은 응답이다. 트랜잭션 안에서만 부른다. */
    private ConnectorAction requirePending(CurrentUser user, UUID actionId) {
        ConnectorAction action = actions.findByPublicIdForUpdate(actionId)
            .filter(found -> found.userId().equals(user.id()))
            .orElseThrow(ConnectorActionDetails::notFound);
        if (action.status() != ActionStatus.PENDING) {
            throw notPending();
        }
        return action;
    }


    private Instant now() {
        return Instant.now(clock);
    }


    private static ApiException notPending() {
        return new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, NOT_PENDING_MESSAGE);
    }


    private static ApiException grantNotAllowed() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "this tool cannot be granted this approval");
    }


    /**
     * 승인의 첫 트랜잭션이 낸 결과다.
     *
     * @param profile 실행을 보낼 profile. 실행하지 않고 끝낸 줄이면 null
     */
    private record Approval(ConnectorAction action, String profile) {
        private static Approval refused(ConnectorAction action) {
            return new Approval(action, null);
        }
    }
}
