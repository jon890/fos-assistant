package com.bifos.assistant.connector.contentdraft.application;

import com.bifos.assistant.connector.action.application.ConnectorWorkLogs;
import com.bifos.assistant.connector.action.application.StoppedSubtaskActions;
import com.bifos.assistant.connector.action.application.ConnectorActionDetails;
import com.bifos.assistant.connector.action.application.ConnectorActionSignals;
import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.contentdraft.application.port.ContentDraftJobStarter;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.ConnectorToolPolicies;
import com.bifos.assistant.chat.attachment.application.ChatContentMutationCoordinator;
import com.bifos.assistant.chat.contentdraft.application.port.ContentDraftBindingAccess;
import com.bifos.assistant.chat.contentdraft.application.ContentDraftSnapshotHash;
import com.bifos.assistant.chat.contentdraft.application.ContentDraftSnapshots;
import com.bifos.assistant.chat.attachment.application.dto.ChatContentMutationTarget;
import com.bifos.assistant.chat.contentdraft.application.dto.ContentDraftSnapshotInput;
import com.bifos.assistant.chat.contentdraft.domain.type.ContentDraftJobStatus;
import com.bifos.assistant.chat.contentdraft.infra.ContentDraftSnapshotRepository;
import com.bifos.assistant.connector.contentdraft.application.dto.ContentDraftSaveTicketPayload;
import com.bifos.assistant.connector.contentdraft.application.dto.PreparedContentDraftApproval;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision.CheckBoundary;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.action.domain.type.GrantPeriod;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.notification.application.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * 원고 snapshot 에 연결된 승인 줄의 승인이다. 승인 controller 가 job 링크로 고른 줄만 여기로 온다.
 *
 * <p>선택과 catalog 준비는 트랜잭션 밖에서, 현재 권한 검사와 jobId 예약은 coordinator 한 번 안에서 끝낸다. 예약을 커밋한 뒤에만
 * worker 시작을 최대 한 번 보낸다. 시작 응답을 잃으면 다시 보내지 않고 UNKNOWN 으로 둔다. 계약은
 * {@code docs/features/chat/content-draft/flow.md} 의 「승인과 jobId 예약」 이 갖는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContentDraftSaveApproval {
    /** 원고 저장 승인 줄이 정책을 빌려 오는 기존 새 글 임시저장 도구다. */
    static final String SAVE_TOOL = "save_draft";
    /** 거절 까닭 그대로 승인 줄에 적는 코드다. 그 밖({@code origin})은 {@code not_executable} 로 적는다. */
    private static final Set<String> REFUSAL_CODES = Set.of(ConnectorAction.TASK_STOPPED, ConnectorAction.DRAFT_STALE,
        ConnectorAction.POLICY_DENIED, ConnectorAction.NOT_EXECUTABLE);

    private final ConnectorActionRepository actions;
    private final ContentDraftSnapshotRepository snapshotRows;
    private final ContentDraftSnapshots snapshots;
    private final ContentDraftBindingAccess bindings;
    private final ConnectorCatalogCache catalog;
    private final ChatContentMutationCoordinator mutations;
    private final ContentDraftJobLocks locks;
    private final ContentDraftSaveTicket tickets;
    private final ObjectProvider<ContentDraftJobStarter> starters;
    private final DecisionFeedbackRecorder feedback;
    private final ApplicationEventPublisher events;
    private final NotificationService notifications;
    private final ConversationNotices conversations;
    private final PlatformTransactionManager transactionManager;
    private final ConnectorApprovalBrowser approvalBrowser;
    /** 원고 저장 job 을 worker 에게 물어 갱신한다. 이 줄을 승인 경로로 쓰는 쪽이라 늦게 꺼낸다 */
    private final ObjectProvider<ContentDraftJobs> jobs;
    private final Clock clock;
    private final ConnectorWorkLogs workLogs;
    private final StoppedSubtaskActions stoppedSubtasks;


    /**
     * 원고 job 링크가 있는 줄을 승인한다. 상시 허락은 주지 않는다. 일반 줄은 {@code ConnectorActionService} 가 맡는다.
     *
     * @return 거절·만료로 끝난 줄, 또는 시작을 보낸 뒤의 줄. 접수한 줄은 저장 결과를 확인할 때까지 EXECUTING 이다
     */
    public ConnectorActionView approve(CurrentUser user, UUID actionId, GrantPeriod grant) {
        return approve(user, actionId, grant, false);
    }


    /**
     * 원고 job 링크가 있는 줄을 승인한다. 원고 저장은 늘 사람의 승인을 받으므로 대화 허락도 주지 않는다(ADR-20261012 /
     * conversation-grant). 나머지는 {@link #approve(CurrentUser, UUID, GrantPeriod)} 와 같다.
     */
    public ConnectorActionView approve(CurrentUser user, UUID actionId, GrantPeriod grant, boolean conversationGrant) {
        if (conversationGrant) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "this tool cannot be granted for the conversation");
        }
        if (grant != null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "this tool cannot be granted standing approval");
        }
        // 원고 저장 플러그인이 「내 브라우저」 를 쓰면 승인 트랜잭션 전에 켜고 브라우저 차례 줄에 선다
        // (docs/features/browser/browser-lock/design.md 의 「승인한 실행의 줄 서기」)
        if (approvalBrowser.require(user, actionId)) {
            return approvalBrowser.approveInTurn(user, actionId, () -> {
                ConnectorActionView view = approveNow(user, actionId);
                // 접수한 원고 저장 worker 는 요청 밖에서 브라우저로 저장한다. 저장 결과를 확인할 때까지 차례를 쥔다
                if (view.status() == ActionStatus.EXECUTING) {
                    approvalBrowser.holdWhileExecuting(user.id(), actionId, () -> jobs.getObject().refreshAction(user, actionId));
                }
                return view;
            });
        }
        return approveNow(user, actionId);
    }


    private ConnectorActionView approveNow(CurrentUser user, UUID actionId) {
        ConnectorAction finished = approvePrepared(user, prepare(user, actionId));
        feedback.record(FeedbackEntry.of(finished.userId(), FeedbackSubjectType.CONNECTOR_ACTION, finished.publicId(),
            FeedbackEventType.APPROVED, FeedbackActor.USER, now()).conversation(finished.conversationId())
            .originExecution(finished.originExecutionId()).version(finished.argsSha256()));
        new ConnectorActionSignals(events, notifications, conversations).publish(finished);
        return new ConnectorActionDetails(actions, catalog, clock).view(finished);
    }


    /** 주인의 줄에 원고 job 링크가 있으면 그 snapshot 공개 ID 다. 인자 글이나 도구 이름으로 고르지 않는다. */
    public Optional<UUID> select(CurrentUser user, UUID actionId) {
        requireNoTransaction();
        return actions.findByPublicId(actionId)
            .filter(action -> action.userId().equals(user.id()))
            .flatMap(action -> snapshotRows.findByJobActionId(action.id()))
            .map(snapshot -> snapshot.publicId());
    }


    /** DB 식별자와 불변 catalog 선언을 잠금 밖에서 준비한다. 준비하지 못한 값은 잠금 안에서 거절로 끝낸다. */
    public PreparedContentDraftApproval prepare(CurrentUser user, UUID actionId) {
        requireNoTransaction();
        var action = actions.findByPublicId(actionId).filter(found -> found.userId().equals(user.id()))
            .orElseThrow(ConnectorActionDetails::notFound);
        var snapshot = snapshotRows.findByJobActionId(action.id()).orElseThrow(ConnectorActionDetails::notFound);
        List<Long> executionIds;
        try {
            executionIds = locks.executionIds(action.originExecutionId(), snapshot.originExecutionId());
        } catch (ContentDraftRefusal ex) {
            executionIds = List.of();
        }
        var stamp = attempt(() -> bindings.prepare(user, snapshot.agentId(), snapshot.bindingId()));
        var manifest = catalog.find(action.connectorId()).orElse(null);
        boolean supported = manifest != null && manifest.snapshot() != null
            && Boolean.TRUE.equals(manifest.snapshot().capabilities().get("start"))
            && Boolean.TRUE.equals(manifest.snapshot().capabilities().get("status"))
            && starters.getIfAvailable() != null;
        return new PreparedContentDraftApproval(actionId, snapshot.id(), snapshot.publicId(),
            snapshot.conversationId(), snapshot.agentId(), executionIds, stamp, manifest, supported);
    }


    /** 바깥 트랜잭션 없이 coordinator 한 번으로 예약을 커밋하고, 커밋 뒤 시작을 최대 한 번 보낸다. */
    ConnectorAction approvePrepared(CurrentUser user, PreparedContentDraftApproval prepared) {
        requireNoTransaction();
        var target = new ChatContentMutationTarget(prepared.conversationId(), List.of());
        Reserved reserved;
        try {
            reserved = mutations.run(user.id(), target, () -> reserve(user, prepared));
        } catch (ContentDraftRefusal ex) {
            return mutations.run(user.id(), target, () -> refuse(user, prepared, ex.code()));
        }
        String ticket;
        JsonNode compiled;
        ContentDraftJobStarter starter;
        try {
            ticket = tickets.issue(reserved.ticket(), reserved.input().expiresAt());
            compiled = ContentDraftSnapshotHash.compile(reserved.input().canonicalDraft(), reserved.input().resolvedAssets());
            starter = starters.getObject();
        } catch (RuntimeException ex) {
            // 아직 시작을 보내지 않았다. 저장 클릭이 없으므로 실패로 끝낸다. 원고가 섞일 수 있어 종류만 남긴다.
            log.warn("원고 저장 시작을 준비하지 못했다 actionId={} kind={}", prepared.actionId(), ex.getClass().getSimpleName());
            return new TransactionTemplate(transactionManager).execute(status -> record(prepared, Outcome.rejected("CONTENT_DRAFT_JOB_UNAVAILABLE")));
        }
        Outcome outcome;
        try {
            outcome = starter.start(reserved.input().binding().profile(), reserved.input().binding().connectorId(), compiled, reserved.ticket(), ticket)
                .map(Outcome::rejected)
                .orElse(Outcome.ACCEPTED);
        } catch (RuntimeException ex) {
            // 보냈는지와 접수됐는지를 모른다. 다시 보내지 않는다. 예외 메시지에는 원격 응답이 섞일 수 있어 종류만 남긴다.
            log.warn("원고 저장 시작 결과를 알 수 없다 actionId={} kind={}", prepared.actionId(), ex.getClass().getSimpleName());
            outcome = Outcome.UNKNOWN;
        }
        Outcome finished = outcome;
        return new TransactionTemplate(transactionManager).execute(status -> record(prepared, finished));
    }


    /**
     * 기존 새 글 임시저장 정책을 지금 선언으로 판정한다. 원고 저장은 상시 허락을 보지 않고 늘 사람의 승인을 받는다.
     *
     * @return 거절이면 빈 값
     */
    static Optional<ToolPolicyDecision> decide(ConnectorManifest manifest, String argsJson) {
        var decision = judge(manifest, argsJson);
        if (decision.decision() == ActionDecision.DENIED) {
            return Optional.empty();
        }
        return Optional.of(new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null, decision.risk(), ToolApproval.ALWAYS));
    }


    /** 지금 선언으로 판정한 날 결과다. 막았으면 그 까닭({@code denyReason})이 있다. */
    private static ToolPolicyDecision judge(ConnectorManifest manifest, String argsJson) {
        Optional<ToolPolicy> closed = ConnectorToolPolicies.find(manifest, SAVE_TOOL).map(policy -> new ToolPolicy(policy.risk(),
            policy.approval() == ToolApproval.NONE ? ToolApproval.REQUIRED : policy.approval(), policy.title(), false, policy.identifiers()));
        return ToolPolicyDecision.decide(ConnectionStatus.READY, true, manifest.schema(), closed, false,
            argsJson.getBytes(StandardCharsets.UTF_8).length, CheckBoundary.NOT_CHECK);
    }


    private Reserved reserve(CurrentUser user, PreparedContentDraftApproval prepared) {
        if (prepared.executionIds().isEmpty()) {
            throw new ContentDraftRefusal("origin");
        }
        var locked = locks.lock(user, prepared.conversationId(), prepared.agentId(), prepared.executionIds(), prepared.actionId(),
            prepared.snapshotRowId());
        var action = locked.action();
        if (action.status() != ActionStatus.PENDING || locked.job().status() != ContentDraftJobStatus.PREVIEW_READY) {
            throw notPending();
        }
        if (stoppedSubtasks.stopped(action)) {
            // 그만둔 하위 작업의 승인이 남았다. 저장하지 않고 끝낸다(multi-task-card 설계 「그만두기」)
            throw new ContentDraftRefusal(ConnectorAction.TASK_STOPPED);
        }
        Instant now = now();
        if (!action.expiresAt().isAfter(now)) {
            throw new ContentDraftRefusal(ContentDraftRefusal.EXPIRED);
        }
        var executable = action.executableArgs();
        if (executable.isEmpty()) {
            throw new ContentDraftRefusal(ConnectorAction.NOT_EXECUTABLE);
        }
        if (!prepared.startSupported() || prepared.stamp() == null || prepared.manifest() == null) {
            throw new ContentDraftRefusal(ConnectorAction.NOT_EXECUTABLE);
        }
        ToolPolicyDecision judged = judge(prepared.manifest(), executable.get());
        if (judged.decision() == ActionDecision.DENIED) {
            // 실행 직전의 다시 판정과 같은 기준으로 정책 막음과 일시 장애를 나눈다(work-tree 설계 「까닭 코드 나누기(PR1)」)
            throw new ContentDraftRefusal(ConnectorAction.refusalOf(judged.denyReason()));
        }
        ContentDraftSnapshotInput input;
        try {
            input = snapshots.requireCurrentSnapshotParticipant(user, prepared.conversationId(), prepared.snapshotId());
        } catch (ApiException ex) {
            throw new ContentDraftRefusal(ConnectorAction.DRAFT_STALE);
        }
        // 준비한 catalog 정책 지문까지 preview 때와 같아야 한다. 현재 DB 판은 참가 함수가 확인했다.
        if (!input.binding().equals(prepared.stamp())) {
            throw new ContentDraftRefusal(ConnectorAction.DRAFT_STALE);
        }
        UUID jobId = UUID.randomUUID();
        // 저장 클릭 전에 작업 기록을 쓴다. 실패하면 이 예약이 되돌려지고 저장을 시작하지 않는다(ADR-20261203 / work-log).
        workLogs.recordApproved(action, ConnectorToolPolicies.find(prepared.manifest(), SAVE_TOOL));
        action.beginExecution(now);
        actions.save(action);
        var job = locked.job();
        job.approve(user.id(), now, jobId.toString());
        snapshotRows.save(locked.snapshot());
        var snapshot = locked.snapshot();
        var stamp = input.binding();
        var payload = new ContentDraftSaveTicketPayload(jobId, snapshot.publicId(), snapshot.snapshotHash(), action.publicId(),
            user.id(), prepared.conversationId(), stamp.bindingId(), stamp.connectionId(), stamp.bindingUpdatedAt(),
            stamp.connectionUpdatedAt(), null, null);
        return new Reserved(jobId, input, payload);
    }


    /** 실행하지 않고 끝낸다. 외부 호출은 없다. */
    private ConnectorAction refuse(CurrentUser user, PreparedContentDraftApproval prepared, String code) {
        var action = actions.findByPublicIdForUpdate(prepared.actionId()).filter(found -> found.userId().equals(user.id()))
            .orElseThrow(ConnectorActionDetails::notFound);
        var snapshot = snapshotRows.lockById(prepared.snapshotRowId()).orElseThrow(ConnectorActionDetails::notFound);
        var job = Optional.ofNullable(snapshot.job()).orElseThrow(ConnectorActionDetails::notFound);
        if (action.status() != ActionStatus.PENDING || job.status() != ContentDraftJobStatus.PREVIEW_READY) {
            throw notPending();
        }
        Instant now = now();
        if (ContentDraftRefusal.EXPIRED.equals(code)) {
            action.expire(now);
        } else {
            action.refuse(REFUSAL_CODES.contains(code) ? code : ConnectorAction.NOT_EXECUTABLE, now);
        }
        // 거절은 작업 기록을 남기기 전에 정해지므로 채울 줄이 없다. job 의 오류 코드는 화면 문구를 고르는 값이라 원고 바뀜과 그 밖만 나눈다.
        job.stale(code.equals(ConnectorAction.DRAFT_STALE) ? ErrorCode.CONTENT_DRAFT_STALE.name() : ConnectorAction.NOT_EXECUTABLE);
        snapshotRows.save(snapshot);
        return actions.save(action);
    }


    /** 시작 결과를 적는다. 이미 다른 경로가 끝낸 상태는 덮지 않는다. */
    private ConnectorAction record(PreparedContentDraftApproval prepared, Outcome outcome) {
        Instant now = now();
        var action = actions.findByPublicIdForUpdate(prepared.actionId()).orElseThrow(ConnectorActionDetails::notFound);
        var snapshot = snapshotRows.lockById(prepared.snapshotRowId()).orElseThrow(ConnectorActionDetails::notFound);
        var job = Optional.ofNullable(snapshot.job()).orElseThrow(ConnectorActionDetails::notFound);
        if (outcome.kind() == Outcome.Kind.ACCEPTED) {
            if (job.running()) {
                job.accepted(now);
            }
        } else if (outcome.kind() == Outcome.Kind.UNKNOWN) {
            if (job.status() == ContentDraftJobStatus.DISPATCHED) {
                job.unknown(now);
            }
            if (action.status() == ActionStatus.EXECUTING) {
                action.unknown(now);
            }
        } else if (job.running() && job.startClaimedAt() == null) {
            job.fail(outcome.errorCode(), now);
            if (action.status() == ActionStatus.EXECUTING) {
                action.fail("unavailable", null, null, now);
            }
        }
        workLogs.settleApproved(action);
        snapshotRows.save(snapshot);
        return actions.save(action);
    }


    private static <T> T attempt(Supplier<T> work) {
        try {
            return work.get();
        } catch (ApiException ignored) {
            return null;
        }
    }


    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }


    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("content draft approval must start outside a transaction");
        }
    }


    private static ApiException notPending() {
        return new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, "this connector action is not waiting for approval");
    }


    private record Reserved(UUID jobId, ContentDraftSnapshotInput input, ContentDraftSaveTicketPayload ticket) {
    }

    private record Outcome(Kind kind, String errorCode) {
        enum Kind {
            ACCEPTED,
            REJECTED,
            UNKNOWN
        }


        static final Outcome ACCEPTED = new Outcome(Kind.ACCEPTED, null);
        static final Outcome UNKNOWN = new Outcome(Kind.UNKNOWN, null);


        static Outcome rejected(String errorCode) {
            return new Outcome(Kind.REJECTED, errorCode);
        }
    }
}
