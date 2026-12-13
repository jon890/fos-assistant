package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.financial.application.PurchaseOrigins;
import com.bifos.assistant.connector.action.application.dto.HandoffNotice;
import com.bifos.assistant.connector.action.application.HandoffOpenings;
import com.bifos.assistant.connector.action.application.ConnectorWorkLogs;
import com.bifos.assistant.connector.connection.application.ConnectorToolPolicies;
import com.bifos.assistant.connector.action.application.ConnectorActionDetails;
import com.bifos.assistant.connector.action.application.ConnectorActionSignals;
import com.bifos.assistant.connector.action.application.StoppedSubtaskActions;
import com.bifos.assistant.connector.approval.application.dto.CheckoutLoginStopped;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionSnapshot;
import com.bifos.assistant.connector.financial.application.dto.ConnectorPurchaseNavigation;
import com.bifos.assistant.connector.financial.application.ConnectorFinancialConflicts;
import com.bifos.assistant.connector.financial.application.ConnectorFinancialGate;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import static com.bifos.assistant.connector.approval.application.ConnectorFinancialProducer.require;

import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionCurrent;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionGuard;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionTicket;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.financial.application.dto.ConnectorExecutionReadContext;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionExecution;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorUnknownDetail;
import com.bifos.assistant.hermes.application.port.ConnectorExecutionUnknown;
import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.hermes.application.dto.ConnectorCallError;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 공개 승인 API 가 위험도 FINANCIAL 과 PURCHASE 줄을 넘기는 금융 승인이다. grant 입력과 자동 재실행을 받지 않는다. */
@Slf4j
@Component
@RequiredArgsConstructor
class ConnectorFinancialApproval {
    private final PurchaseOrigins origins;
    private final ConnectorExecutionCurrent current;
    private final ConnectorExecutionGuard guard;
    private final ConnectorExecutionTicket tickets;
    private final ConnectorFinancialConflicts conflicts;
    private final ConnectorFinancialGate gate;
    private final AppUserRepository users;
    private final ConnectorActionRepository actions;
    private final ConnectorActionExecutionRepository contents;
    private final HermesConnectorClient hermes;
    private final DecisionFeedbackRecorder feedback;
    private final LiveProperties<DelegationProperties> delegation;
    private final NotificationService notifications;
    private final ConversationNotices conversations;
    private final ApplicationEventPublisher events;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;
    private final ConnectorActionBodies bodies;
    private final ConnectorWorkLogs workLogs;
    private final StoppedSubtaskActions stoppedSubtasks;
    private final HandoffOpenings openings;


    Optional<ConnectorActionView> checkPurchaseOrigin(ConnectorAction action) {
        if (stoppedSubtasks.stopped(action)) {
            return new TransactionTemplate(transactionManager).execute(status -> {
                users.findByIdForUpdate(action.userId()).orElseThrow(ConnectorActionDetails::notFound);
                var locked = actions.findByPublicIdForUpdate(action.publicId()).orElseThrow(ConnectorActionDetails::notFound);
                require(locked.status() == ActionStatus.PENDING && stoppedSubtasks.stopped(locked));
                locked.refuse(ConnectorAction.TASK_STOPPED, clock.instant());
                new ConnectorActionSignals(events, notifications, conversations).publishAfterCommit(List.of(actions.save(locked)));
                return Optional.of(ConnectorActionDetails.view(locked, Optional.empty()));
            });
        }
        require(origins.allows(action.userId(), action.originExecutionId(), action.conversationId()));
        return Optional.empty();
    }


    ConnectorActionView approve(CurrentUser user, UUID actionId) {
        require(!TransactionSynchronizationManager.isActualTransactionActive());
        gate.requireOpen();
        var owned = actions.findByPublicId(actionId).orElseThrow(ConnectorActionDetails::notFound);
        if (!Objects.equals(user.id(), owned.userId())) {
            throw ConnectorActionDetails.notFound();
        }
        ConnectorExecutionReadContext context = current.readContext(actionId);
        var catalog = current.readCatalog(context);
        var manifest = ConnectorManifests.find(hermes, context.connectorId()).orElseThrow(ConnectorFinancialProducer::rejected);
        require(catalog.guard().equals(guard.read(manifest)));
        ConnectorFinancialProducer.verified(hermes, manifest, context.profile(), context.bindingId(), context.connectionId(),
            context.connectionUpdatedAt());
        var tx = new TransactionTemplate(transactionManager);
        ConnectorExecutionSnapshot snapshot = tx.execute(status -> {
            users.findByIdForUpdate(user.id()).orElseThrow(ConnectorActionDetails::notFound);
            var action = actions.findByPublicIdForUpdate(actionId).orElseThrow(ConnectorActionDetails::notFound);
            require(Objects.equals(action.userId(), user.id()) && action.status() == ActionStatus.PENDING);
            if (stoppedSubtasks.stopped(action)) {
                // 그만둔 하위 작업의 승인이 남았다. 실행하지 않고 끝낸다(multi-task-card 설계 「그만두기」)
                action.refuse(ConnectorAction.TASK_STOPPED, clock.instant());
                new ConnectorActionSignals(events, notifications, conversations).publishAfterCommit(List.of(actions.save(action)));
                return null;
            }
            var row = contents.findByActionIdForUpdate(action.id()).orElseThrow(ConnectorFinancialProducer::rejected);
            var checked = current.validateLocked(context, catalog, action, row);
            require(action.expiresAt().isAfter(clock.instant()));
            conflicts.requireAvailable(row.requestKey(), action.id());
            // 준비와 승인 사이의 재기동으로 key 파일 설정을 비우거나 계좌를 목록에서 뺐으면 여기서 막는다.
            // key 는 기동 뒤 처음 읽은 값을 쓰므로 실행 중에 파일만 지워서는 닫히지 않는다.
            gate.requireOpen();
            if (checked.expectedTotalKrw().isEmpty()) {
                gate.requireScope(user.id(), checked.scopeJson());
            }
            // 실행 직전에 작업 기록을 쓴다. 실패하면 승인이 되돌려지고 주문은 나가지 않는다(스펙 open-agent-tools DECISION30).
            workLogs.recordApproved(action, ConnectorToolPolicies.find(manifest, action.toolName()), checked.executionArgsJson());
            action.beginExecution(clock.instant());
            feedback.record(entry(action, FeedbackEventType.APPROVED, FeedbackActor.USER));
            return checked;
        });
        if (snapshot == null) {
            return ConnectorActionDetails.view(actions.findByPublicId(actionId).orElseThrow(ConnectorActionDetails::notFound), Optional.of(manifest));
        }
        return ConnectorActionDetails.view(run(user, actionId, context, manifest, snapshot, null, false), Optional.of(manifest));
    }


    /**
     * 승인 트랜잭션이 {@code EXECUTING} 으로 옮긴 줄의 실행을 한 번 보내고 결과를 판정한다. 처음 승인과 이어 가기(browser-cowork spec
     * REQ8)가 같이 쓴다. ticket 은 실행마다 새로 낸다. 이어 가기 도구가 이어 간 결과는 그 도구의 결과로 모델에게 가므로 자동 turn 으로 다시 전하지 않는다.
     *
     * <p>주문서 채우기가 로그인 화면에서 멈춰 기다리면 넘기기 알림과 자동 turn 을 미루고 {@link CheckoutLoginStopped} 를 낸다. 받는 쪽이 저장한 로그인으로
     * 다시 로그인한 뒤 이어 가거나 미룬 것을 낸다(in-chat-login 설계 「PR3 승인한 주문서 채우기」).
     *
     * @param resume 이어 갈 탭과 단계. 처음 승인이면 null
     * @param toolDelivers 이어 가기 도구가 결과를 기다려 모델에게 전하는가. Control Plane 이 이어 가면 거짓이다
     */
    ConnectorAction run(CurrentUser user, UUID actionId, ConnectorExecutionReadContext context, ConnectorManifest manifest,
        ConnectorExecutionSnapshot snapshot, ConnectorApprovedExecution.Resume resume, boolean toolDelivers) {
        var tx = new TransactionTemplate(transactionManager);
        var expectedTotal = snapshot.expectedTotalKrw();
        CallResult result = null;
        ConnectorUnknownDetail unknown = null;
        String ticket = null;
        try {
            ticket = tickets.issue(actionId);
        } catch (RuntimeException failure) {
            // 발급 실패는 실행 HTTP를 보내지 않은 것이 분명하다. 재발급하지 않는다. 원문과 ticket은 남기지 않는다.
            log.warn("금융 실행 ticket 발급 실패 actionId={} kind={}", actionId, failure.getClass().getSimpleName());
            result = CallResult.failure(ConnectorCallError.UNAVAILABLE);
        }
        if (ticket != null) {
            try {
                result = hermes.executeApproved(context.profile(), context.connectorId(), context.hermesTool(),
                    new ConnectorApprovedExecution(ticket, snapshot.executionArgsJson(), snapshot.executionArgsSha256(), sent(manifest, snapshot, resume)));
            } catch (ConnectorExecutionUnknown failure) {
                unknown = failure.detail().flatMap(manifest.unknownErrors()::admit).orElse(null);
            } catch (RuntimeException failure) {
                // 전송 응답을 잃으면 UNKNOWN으로 남기고 다시 실행하지 않는다.
                log.warn("금융 실행 결과 불명 actionId={} kind={}", actionId, failure.getClass().getSimpleName());
            }
        }
        CallResult executed = manifest.unknownErrors().admitUpstream(result);
        ConnectorUnknownDetail received = unknown;
        return tx.execute(status -> {
            users.findByIdForUpdate(user.id()).orElseThrow(ConnectorActionDetails::notFound);
            var action = actions.findByPublicIdForUpdate(actionId).orElseThrow(ConnectorActionDetails::notFound);
            if (action.status() == ActionStatus.EXECUTING) {
                var row = contents.findByActionIdForUpdate(action.id()).orElseThrow(ConnectorFinancialProducer::rejected);
                boolean deferred = false;
                Optional<HandoffNeed> handed = Optional.empty();
                if (expectedTotal.isPresent()) {
                    handed = settleCheckout(action, row, executed, expectedTotal.getAsLong(), snapshot.executionArgsJson());
                    deferred = relogin(action, handed);
                } else if (executed != null && executed.ok() && row.consumedAt() == null) {
                    // claim 없이 온 성공은 「claim 성공 없이 금융 POST 를 보내지 않는다」 는 계약과 어긋난다. 보냈는지 가릴 수 없으므로
                    // 성공과 실패 어느 쪽으로도 확정하지 않고 UNKNOWN 으로 남긴다(ADR-20261012 / financial-unsent-proof 개정).
                    // 응답 본문은 주문의 증거가 아니라 저장하지 않고, 진단에는 승인 번호만 남긴다.
                    log.warn("금융 실행 프로토콜 불일치: claim 없이 성공 응답을 받았다 actionId={}", actionId);
                    action.unknown(clock.instant());
                } else if (executed != null && executed.ok()) {
                    bodies.succeed(action, clip(executed.result().toString()), clock.instant());
                    feedback.record(entry(action, FeedbackEventType.EXECUTION_SUCCEEDED, FeedbackActor.SYSTEM));
                } else {
                    ConnectorFinancialOutcome.settle(action, row, executed, received, bodies, clock.instant());
                    if (action.status() == ActionStatus.FAILED) {
                        feedback.record(entry(action, FeedbackEventType.EXECUTION_FAILED, FeedbackActor.SYSTEM).reason(action.errorCode()));
                    }
                }
                if (action.status() == ActionStatus.FAILED || action.status() == ActionStatus.UNKNOWN) {
                    // 같은 오류 어휘라도 claim 을 썼는지와 응답을 받았는지로 실패한 단계를 가린다. 인자와 결과 글은 남기지 않는다.
                    log.warn("금융 실행이 성공 없이 끝났다 actionId={} status={} errorCode={} claimed={} responded={}", actionId,
                        action.status(), action.errorCode(), row.consumedAt() != null, executed != null);
                }
                workLogs.settleApproved(action);
                if (toolDelivers && action.resultDeliveredAt() == null) {
                    action.markDelivered(clock.instant());
                }
                if (deferred) {
                    // 이어 갈 단계가 있는 로그인 멈춤이다. 저장한 로그인으로 다시 로그인한 뒤 이어 가거나 알린다(in-chat-login 설계 「PR3 승인한 주문서 채우기」).
                    // 그동안 다른 turn 이 끝나도 자동 turn 이 기다림을 전하지 않게 전한 것으로 둔다
                    boolean redeliver = action.resultDeliveredAt() == null;
                    if (redeliver) {
                        action.markDelivered(clock.instant());
                    }
                    events.publishEvent(new CheckoutLoginStopped(action.publicId(), action.userId(), redeliver));
                } else if (handed.isPresent()) {
                    // 결과 판정이 넘긴 화면이다. 플러그인 알림이 낸 넘기기와 같은 종류와 갈 곳으로 알리고 변경 사건을 낸다. 결제 경로라 보고 있는 대화여도 알린다
                    openings.announce(action, HandoffNotice.of(manifest.title()).evenWhenWatching());
                } else {
                    new ConnectorActionSignals(events, notifications, conversations).publishAfterCommit(List.of(action));
                }
            }
            return action;
        });
    }


    /**
     * 플러그인에 보낼 이어 가기 칸이다. 처음 승인한 주문서 채우기는 플러그인이 구매 탭 허락을 선언했으면 나눈 흐름의 첫 단계 {@code start} 를 탭 없이
     * 보낸다(docs/features/connectors/purchase-flow/design.md 의 「실패와 일관성」). 선언이 없거나 읽지 못하면 지금처럼 단계 없이 보낸다.
     */
    private static ConnectorApprovedExecution.Resume sent(ConnectorManifest manifest, ConnectorExecutionSnapshot snapshot,
        ConnectorApprovedExecution.Resume resume) {
        if (resume != null || snapshot.expectedTotalKrw().isEmpty()) {
            return resume;
        }
        try {
            return ConnectorPurchaseNavigation.read(manifest).map(found -> new ConnectorApprovedExecution.Resume(null, "start")).orElse(null);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }


    /**
     * 주문서 채우기는 결과 판정이 끝내고 결제나 탭 확인을 넘긴다(ADR-20261113 / purchase-checkout). 잠근 줄만 받는다.
     *
     * @return 결과 판정이 연 넘기기의 종류. 넘기지 않았으면 빈 값
     */
    private Optional<HandoffNeed> settleCheckout(ConnectorAction action, ConnectorActionExecution row, CallResult executed, long expectedTotalKrw,
        String executionArgsJson) {
        Optional<HandoffNeed> need = ConnectorCheckoutOutcome.settle(action, row, executed, expectedTotalKrw, executionArgsJson, bodies,
            clock.instant());
        if (action.status() == ActionStatus.SUCCEEDED) {
            feedback.record(entry(action, FeedbackEventType.EXECUTION_SUCCEEDED, FeedbackActor.SYSTEM));
        } else if (action.status() == ActionStatus.FAILED) {
            feedback.record(entry(action, FeedbackEventType.EXECUTION_FAILED, FeedbackActor.SYSTEM).reason(action.errorCode()));
        }
        return need;
    }


    /** 로그인 화면에서 멈춰 넘기기 알림과 변경 사건을 다시 로그인 뒤로 미루는가. */
    private static boolean relogin(ConnectorAction action, Optional<HandoffNeed> handed) {
        return handed.filter(HandoffNeed.LOGIN::equals).isPresent() && action.status() == ActionStatus.WAITING && action.conversationId() != null;
    }


    private FeedbackEntry entry(ConnectorAction action, FeedbackEventType type, FeedbackActor actor) {
        return FeedbackEntry.of(action.userId(), FeedbackSubjectType.CONNECTOR_ACTION, action.publicId(), type, actor, clock.instant())
            .conversation(action.conversationId()).originExecution(action.originExecutionId()).version(action.argsSha256());
    }


    private String clip(String text) {
        int max = delegation.current().outputMaxChars();
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max);
    }
}
