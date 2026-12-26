package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.action.application.ConnectorWorkLogs;
import com.bifos.assistant.connector.action.application.ScheduledWriteGrants;
import com.bifos.assistant.connector.action.application.ConnectorActionDetails;
import com.bifos.assistant.connector.action.application.ConnectorActionSignals;
import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.approval.application.dto.ConnectorConversationGrantView;
import com.bifos.assistant.connector.approval.application.dto.ConnectorGrantView;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.ListedTools;
import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorConversationGrantRepository;
import com.bifos.assistant.connector.action.infra.ConnectorToolGrantRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionTemplate;

/** 상시 허락과 만료, 중단된 실행, 연결 변경 때의 승인 줄 정리를 맡는다. */
@Slf4j
class ConnectorActionLifecycle {
    private static final String EXECUTING_MESSAGE = "an approved action of this connection is still executing";

    private final ConnectorActionRepository actions;
    private final ConnectorActionExecutionRepository contents;
    private final AppUserRepository users;
    private final ConnectorToolGrantRepository grants;
    private final ConnectorConversationGrantRepository conversationGrants;
    private final ConversationRepository conversations;
    private final AgentRepository agents;
    private final ConnectorActionDetails details;
    private final ConnectorActionSignals signals;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final ConnectorActionBodies bodies;
    private final ConnectorWorkLogs workLogs;
    private final PurchasePaymentExecutions finalPayments;
    private final ScheduledWriteGrants scheduledWrites;


    ConnectorActionLifecycle(
        ConnectorActionRepository actions,
        ConnectorActionExecutionRepository contents,
        AppUserRepository users,
        ConnectorToolGrantRepository grants,
        ConnectorConversationGrantRepository conversationGrants,
        ConversationRepository conversations,
        AgentRepository agents,
        ConnectorActionDetails details,
        ConnectorActionSignals signals,
        TransactionTemplate transactions,
        ConnectorActionBodies bodies,
        Clock clock,
        ConnectorWorkLogs workLogs, PurchasePaymentExecutions finalPayments, ScheduledWriteGrants scheduledWrites) {
        this.scheduledWrites = scheduledWrites;
        this.finalPayments = finalPayments;
        this.workLogs = workLogs;
        this.actions = actions;
        this.contents = contents;
        this.users = users;
        this.grants = grants;
        this.conversationGrants = conversationGrants;
        this.conversations = conversations;
        this.agents = agents;
        this.details = details;
        this.signals = signals;
        this.transactions = transactions;
        this.clock = clock;
        this.bodies = bodies;
    }


    /**
     * 내 상시 허락 가운데 유효한 것이다.
     *
     * <p>지금 선언이 상시 허락을 닫은 도구의 줄은 내지 않는다(ADR-065). 판정이 그 줄을 보지 않아 효력이 없다.
     * 그런 줄은 {@link #revokeClosedGrants} 가 곧 거둔다. 카탈로그를 읽지 못했으면 낸다.
     */
    List<ConnectorGrantView> grants(CurrentUser user) {
        Map<String, Optional<ConnectorManifest>> manifests = new HashMap<>();
        List<ConnectorGrantView> views = new ArrayList<>();
        for (ConnectorAction grant : grants.findActiveByUserId(user.id(), now())) {
            Optional<ToolPolicy> declared = manifests
                .computeIfAbsent(grant.connectorId(), details::readManifest)
                .flatMap(manifest -> ConnectorToolPolicies.find(manifest, grant.toolName()));
            if (declared.isPresent() && !declared.get().grantable()) {
                continue;
            }
            views.add(ConnectorGrantView.from(
                grant, declared.map(ToolPolicy::title).orElse(null)));
        }
        return views;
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
    int revokeClosedGrants(Instant now) {
        Map<String, Optional<ConnectorManifest>> manifests = new HashMap<>();
        List<Long> closed = grants.findActive(now).stream()
            .filter(grant -> manifests
                .computeIfAbsent(grant.connectorId(), details::readManifest)
                .flatMap(manifest -> ConnectorToolPolicies.find(manifest, grant.toolName()))
                .filter(declared -> !declared.grantable())
                .isPresent())
            .map(ConnectorAction::id)
            .toList();
        if (closed.isEmpty()) {
            return 0;
        }
        Integer revoked = transactions.execute(status -> grants.revokeAll(closed, now));
        return revoked == null ? 0 : revoked;
    }


    /**
     * 지금 선언이 대화 허락을 닫은 도구의 유효한 대화 허락 줄을 거둔다(ADR-20261012 / conversation-grant).
     *
     * <p>까닭과 건드리지 않는 줄은 {@link #revokeClosedGrants} 와 같다. 선언이 닫혔다 다시 열려도 앞선 허락이 되살아나지 않는다.
     *
     * @return 거둔 건수
     */
    int revokeClosedConversationGrants(Instant now) {
        Map<String, Optional<ConnectorManifest>> manifests = new HashMap<>();
        List<Long> closed = conversationGrants.findActive(now).stream()
            .filter(grant -> manifests
                .computeIfAbsent(grant.connectorId(), details::readManifest)
                .flatMap(manifest -> ConnectorToolPolicies.find(manifest, grant.toolName()))
                .filter(declared -> !declared.conversationGrantable())
                .isPresent())
            .map(ConnectorAction::id)
            .toList();
        if (closed.isEmpty()) {
            return 0;
        }
        Integer revoked = transactions.execute(status -> conversationGrants.revokeAll(closed, now));
        return revoked == null ? 0 : revoked;
    }


    /**
     * 허락을 거둔다. 허락의 번호는 그 허락을 준 승인 줄의 번호다. 남의 허락은 없는 것과 같은 응답이다. 있는지를 알리지 않는다.
     */
    void revokeGrant(CurrentUser user, Long grantId) {
        ConnectorAction grant = grants.findOwn(grantId, user.id()).orElseThrow(ConnectorActionDetails::notFound);
        grants.revokeAll(List.of(grant.id()), now());
    }


    /**
     * 그 대화에서 계속 허용 중인 도구다(ADR-20261012 / conversation-grant). 지금 선언이 대화 허락을 닫은 도구는 판정이 보지 않아
     * 효력이 없으므로 내지 않는다. 카탈로그를 읽지 못했으면 낸다.
     *
     * <p>허락은 그 실행의 에이전트에만 통한다. 위임 자식처럼 대화의 에이전트와 다른 에이전트에 준 허락이면 그 이름을 함께 낸다.
     *
     * @param conversationId 주인인 것을 이미 확인한 대화의 번호
     */
    List<ConnectorConversationGrantView> conversationGrants(CurrentUser user, Long conversationId) {
        Map<String, Optional<ConnectorManifest>> manifests = new HashMap<>();
        List<ConnectorConversationGrantView> views = new ArrayList<>();
        List<ConnectorAction> active = conversationGrants.findActiveInConversation(user.id(), conversationId, now());
        Long conversationAgent = conversations.findById(conversationId).map(Conversation::agentId).orElse(null);
        Map<Long, String> otherAgents = agents
            .findAllById(active.stream()
                .map(ConnectorAction::agentId)
                .filter(agentId -> !Objects.equals(agentId, conversationAgent))
                .collect(Collectors.toSet()))
            .stream()
            .collect(Collectors.toMap(Agent::id, Agent::name));
        for (ConnectorAction grant : active) {
            Optional<ToolPolicy> declared = manifests
                .computeIfAbsent(grant.connectorId(), details::readManifest)
                .flatMap(manifest -> ConnectorToolPolicies.find(manifest, grant.toolName()));
            if (declared.isPresent() && !declared.get().conversationGrantable()) {
                continue;
            }
            views.add(ConnectorConversationGrantView.from(
                grant, declared.map(ToolPolicy::title).orElse(null), otherAgents.get(grant.agentId())));
        }
        return views;
    }


    /**
     * 승인 줄마다 대화의 에이전트와 다른 요청 에이전트의 이름표다. 위임 자식이 만든 승인 카드에 「○○이 요청」 을 붙인다
     * (docs/features/agent/agent-team/design.md 의 「승인 카드」). 대화의 에이전트가 만든 줄과 에이전트가 없는 줄은 빠진다.
     *
     * @param conversationId 주인인 것을 이미 확인한 대화의 번호
     * @param actionIds 이름표를 붙일 승인 줄. 그 대화와 그 사용자의 줄만 본다
     */
    Map<UUID, AgentLabel> requestersOf(CurrentUser user, Long conversationId, Collection<UUID> actionIds) {
        if (actionIds.isEmpty()) {
            return Map.of();
        }
        Long conversationAgent = conversations.findById(conversationId).map(Conversation::agentId).orElse(null);
        List<ConnectorAction> others = actions
            .findByConversationIdAndUserIdAndPublicIdIn(conversationId, user.id(), actionIds).stream()
            .filter(action -> action.agentId() != null && !action.agentId().equals(conversationAgent))
            .toList();
        if (others.isEmpty()) {
            return Map.of();
        }
        Map<Long, Agent> found = agents
            .findAllById(others.stream().map(ConnectorAction::agentId).collect(Collectors.toSet()))
            .stream()
            .collect(Collectors.toMap(Agent::id, Function.identity()));
        return others.stream()
            .collect(Collectors.toMap(
                ConnectorAction::publicId,
                action -> AgentLabel.of(found.get(action.agentId()))));
    }


    /**
     * 대화 허락을 거둔다. 남의 허락과 다른 대화의 허락은 없는 것과 같은 응답이다. 같은 대화의 같은 에이전트에 준 그 도구의 허락을
     * 모두 거둔다. 사용자가 고른 것은 그 줄이 아니라 그 도구를 다시 묻는 것이다.
     */
    void revokeConversationGrant(CurrentUser user, Long conversationId, Long grantId) {
        ConnectorAction grant = conversationGrants.findOwnInConversation(grantId, user.id(), conversationId)
            .orElseThrow(ConnectorActionDetails::notFound);
        Instant now = now();
        conversationGrants.revokeAllOfTool(
            grant.userId(), grant.conversationId(), grant.agentId(), grant.connectorId(), grant.toolName(), now);
        // 지운 에이전트를 정리해 에이전트가 빈 줄은 위 갱신에 걸리지 않는다. 고른 줄 자체는 거둔다.
        conversationGrants.revokeAll(List.of(grant.id()), now);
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
    int expire(Instant now) {
        List<ConnectorAction> dueActions = actions.findByStatusAndExpiresAtBefore(ActionStatus.PENDING, now);
        Map<String, Optional<ConnectorManifest>> manifests = new HashMap<>();
        dueActions.stream()
            .filter(due -> due.conversationId() != null)
            .forEach(due -> manifests.computeIfAbsent(due.connectorId(), details::readManifest));
        int expired = 0;
        for (ConnectorAction due : dueActions) {
            try {
                // 줄을 잠그고 다시 읽는다. 그 사이 승인이나 거절이 끝났으면 건드리지 않는다.
                Optional<ConnectorAction> changed = transactions.execute(status -> actions.findByPublicIdForUpdate(
                    due.publicId())
                    .filter(action -> action.status() == ActionStatus.PENDING
                        && action.expiresAt().isBefore(now))
                    .map(action -> {
                        action.expire(now);
                        ConnectorAction saved = actions.save(action);
                        signals.notifyExpired(saved, manifests.getOrDefault(saved.connectorId(), Optional.empty()));
                        return saved;
                    }));
                if (changed.isPresent()) {
                    signals.publish(changed.get());
                    expired++;
                }
            } catch (RuntimeException ex) {
                log.warn(
                    "승인 줄을 만료로 바꾸지 못했다 actionId={} kind={}",
                    due.publicId(),
                    ex.getClass().getSimpleName());
            }
        }
        return expired;
    }


    /**
     * 실행을 보낸 채 서버가 내려가 {@code EXECUTING} 으로 남은 줄을 끝낸다. 다시 실행하지 않는다.
     *
     * <p>금융 줄은 claim 이 소비되지 않았으면 보내지 않은 것이 분명해 실패로, 소비됐으면 결과를 모르는 것으로 끝낸다
     * (ADR-20261012 / financial-unsent-proof). 그 밖의 줄은 결과를 모르는 것으로 끝낸다. 기동 중에도 claim 이 들어올 수
     * 있어 줄마다 claim 과 같은 순서로 잠근다.
     * 함께 준 대화 허락도 거둔다.
     *
     * <p>원고 job 링크가 있는 줄은 job 이 수명을 소유한다. {@link ContentDraftJobExpirer} 가 job 과 함께 끝낸다.
     *
     * @return 바꾼 건수
     */
    int markInterrupted(Instant now) {
        return settleAll(
            actions.findByStatusWithoutContentJob(ActionStatus.EXECUTING),
            now,
            "기동 전에 끊긴 실행 줄을 정리하지 못했다");
    }


    /**
     * 실행을 보낸 지 오래됐는데 {@code EXECUTING} 으로 남은 줄을 {@link #markInterrupted} 와 같은 규칙으로 끝낸다. 다시 실행하지
     * 않는다. 함께 준 대화 허락도 거둔다.
     *
     * <p>실행은 끝났는데 결과를 적는 저장이 실패하면 줄이 이 상태로 남고, 그 연결의 해제와 다시 등록이 다음 기동까지
     * 막힌다. 결과를 적는 쪽은 {@code EXECUTING} 이 아닌 줄을 건드리지 않으므로 늦게 온 결과와 겹쳐도 안전하다.
     *
     * @param before 이 시각보다 먼저 승인한 줄만 바꾼다. 실행의 시간 제한보다 넉넉히 앞선 시각을 준다
     * @return 바꾼 건수
     */
    int markStale(Instant before, Instant now) {
        return settleAll(
            actions.findByStatusWithoutContentJobDecidedBefore(ActionStatus.EXECUTING, before),
            now,
            "오래 남은 실행 줄을 정리하지 못했다");
    }


    private int settleAll(List<ConnectorAction> candidates, Instant now, String failureLog) {
        int changed = 0;
        for (ConnectorAction candidate : candidates) {
            try {
                Optional<ConnectorAction> settled = transactions.execute(status -> {
                    // claim 과 발급이 잡는 순서(사용자, 승인 줄, 실행 줄)를 지킨다.
                    users.findByIdForUpdate(candidate.userId()).orElseThrow(ConnectorActionDetails::notFound);
                    return actions.findByPublicIdForUpdate(candidate.publicId())
                        .filter(action -> action.status() == ActionStatus.EXECUTING)
                        .map(action -> {
                            var content = contents.findByActionIdForUpdate(action.id()).orElse(null);
                            var finalPayment = finalPayments.interrupted(action, content, now);
                            if (!finalPayment) {
                                ConnectorFinancialOutcome.settle(action, content, null, bodies, now);
                            }
                            // 두 분기 가운데 하나로 승인 줄을 끝낸 뒤에 부른다. 증거를 열지 못해 interrupted 가 거짓이어도 결제 묶음(새 승인 카드, 다시 누르기)이 남지 않는다
                            finalPayments.paymentSettled(action);
                            finalPayments.resubmitInterrupted(action);
                            action.revokeConversationGrant(now);
                            // 승인 카드 줄의 작업 기록도 같은 결과(실패나 결과 모름)로 채운다(ADR-20261203 / work-log)
                            workLogs.settleApproved(action);
                            return actions.save(action);
                        });
                });
                if (settled.isPresent()) {
                    signals.publish(settled.get());
                    changed++;
                }
            } catch (RuntimeException ex) {
                log.warn("{} actionId={} kind={}", failureLog, candidate.publicId(), ex.getClass().getSimpleName());
            }
        }
        return changed;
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
    void rejectPendingFor(ConnectorConnection connection, Instant now) {
        if (actions.existsByUserIdAndConnectorIdAndStatus(
            connection.userId(), connection.connectorId(), ActionStatus.EXECUTING)) {
            throw new ApiException(ErrorCode.CONNECTOR_ACTION_EXECUTING, EXECUTING_MESSAGE);
        }
        List<ConnectorAction> pending = actions.findByUserIdAndConnectorIdAndStatusForUpdate(
            connection.userId(), connection.connectorId(), ActionStatus.PENDING);
        pending.forEach(action -> action.refuse(ConnectorAction.CONNECTION_CHANGED, now));
        List<ConnectorAction> rejected = actions.saveAll(pending);
        grants.revokeAllOfConnector(connection.userId(), connection.connectorId(), now);
        conversationGrants.revokeAllOfConnector(connection.userId(), connection.connectorId(), now);
        // 예약 작업의 24시간 허용은 플러그인을 가리지 않으므로 어느 연결이 바뀌어도 모두 거둔다
        scheduledWrites.revokeDays(connection.userId(), now);
        signals.publishAfterCommit(rejected);
    }


    /**
     * 표준 플러그인 연결 확인이 받은 도구 목록에서 읽기 표시가 없거나 빠진 도구의 유효한 상시 허락을 거둔다. 연결 확인의 트랜잭션 안에서
     * 부른다(ADR-20261101 / plugin-without-assistant-json).
     *
     * <p>판정이 읽기 표시 없는 도구의 허락을 보지 않아 효력은 이미 없다. 그래도 거둬 두어 서버가 표시를 다시 달 때 앞선 허락이 조용히
     * 되살아나지 않게 한다. 답을 기다리는 줄은 건드리지 않는다. 그 줄은 승인할 때 지금 표시로 다시 본다.
     */
    void revokeUnmarkedGrants(ConnectorConnection connection, ListedTools listed, Instant now) {
        List<Long> unmarked = grants
            .findActiveByUserIdAndConnectorId(connection.userId(), connection.connectorId(), now).stream()
            .filter(grant -> !listed.readOnly(grant.toolName()))
            .map(ConnectorAction::id)
            .toList();
        if (!unmarked.isEmpty()) {
            grants.revokeAll(unmarked, now);
        }
    }


    /**
     * 그 에이전트에서 연결을 뗄 때 그 에이전트의 실행이 판정한 줄만 거절한다. 트랜잭션 안에서 부른다.
     *
     * <p>상시 허락은 건드리지 않는다. 허락은 사용자와 커넥터에 묶여 같은 연결을 붙인 다른 에이전트에도 걸린다. 대화 허락은
     * 에이전트에 묶이므로 그 에이전트의 것만 거둔다. 다시 붙여도 돌아오지 않는다.
     * {@code EXECUTING} 이 남은 줄이 있으면 {@code CONNECTOR_ACTION_EXECUTING} 으로 거절한다. 실행이 그 profile 의 값으로
     * 돌고 있어 그 사이 떼면 결과를 알 수 없다. 부르는 쪽이 사용자 행을 잠근 채 부르고 승인도 같은 행을 먼저 잠그므로
     * 줄을 따로 잠그지 않는다.
     */
    void rejectPendingFor(ConnectorConnection connection, Long agentId, Instant now) {
        if (!actions.findByUserIdAndConnectorIdAndAgentIdAndStatus(
            connection.userId(), connection.connectorId(), agentId, ActionStatus.EXECUTING)
            .isEmpty()) {
            throw new ApiException(ErrorCode.CONNECTOR_ACTION_EXECUTING, EXECUTING_MESSAGE);
        }
        List<ConnectorAction> pending = actions.findByUserIdAndConnectorIdAndAgentIdAndStatus(
            connection.userId(), connection.connectorId(), agentId, ActionStatus.PENDING);
        pending.forEach(action -> action.refuse(ConnectorAction.CONNECTION_CHANGED, now));
        conversationGrants.revokeAllOfAgent(connection.userId(), connection.connectorId(), agentId, now);
        signals.publishAfterCommit(actions.saveAll(pending));
    }


    /**
     * 맡긴 일 카드 하나의 기다리는 승인 줄을 거절로 닫는다. 그 카드를 그만둘 때 트랜잭션 안에서 부른다(single-chat-ui 설계 「그만두기」).
     *
     * <p>줄은 번호 순으로 잠근다. 승인은 사용자 행 다음 승인 줄을 잠그므로, 여기서 본 뒤에 새로 {@code EXECUTING} 이 되는 줄은 없다.
     * {@code WAITING} 과 {@code UNKNOWN} 줄은 바꾸지 않는다. 사건은 커밋한 뒤에 낸다.
     *
     * @param refuseIfExecuting 참이면 {@code EXECUTING} 줄이 하나라도 있을 때 아무것도 바꾸지 않는다. 승인한 실행이 도는 동안은 그만두지 않는다
     * @return 닫은 줄 수. {@code refuseIfExecuting} 때문에 바꾸지 않았으면 -1
     */
    int refusePendingOfTask(Long userId, Collection<UUID> actionIds, boolean refuseIfExecuting, Instant now) {
        if (actionIds.isEmpty()) {
            return 0;
        }
        List<ConnectorAction> locked = actions.findByUserIdAndPublicIdInForUpdate(userId, actionIds);
        if (refuseIfExecuting && locked.stream().anyMatch(action -> action.status() == ActionStatus.EXECUTING)) {
            return -1;
        }
        List<ConnectorAction> pending = locked.stream().filter(action -> action.status() == ActionStatus.PENDING).toList();
        pending.forEach(action -> action.refuse(ConnectorActionService.TASK_STOPPED, now));
        signals.publishAfterCommit(actions.saveAll(pending));
        return pending.size();
    }


    private Instant now() {
        return Instant.now(clock);
    }
}
