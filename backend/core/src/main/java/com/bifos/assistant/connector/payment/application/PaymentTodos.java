package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.port.ResumedPayments;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentRoot;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.followup.application.PaymentFollowUps;
import com.bifos.assistant.followup.application.dto.FollowUpClosed;
import com.bifos.assistant.followup.application.dto.PaymentTodo;
import com.bifos.assistant.followup.application.dto.PaymentTodoProgress;
import com.bifos.assistant.followup.application.dto.PaymentTodoReadiness;
import com.bifos.assistant.followup.application.port.PaymentTodoStates;
import com.bifos.assistant.followup.application.service.FollowUpProgress;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결제 할 일과 결제 묶음을 잇는다(스펙 REQ8, 설계 「다시 알림 시계와 할 일로 내리기(REQ7, REQ8, PR2)」). 할 일의 "지금 하기" 는 묶음을 주문 내역 읽기부터 다시 시작하고, 사람이 할
 * 일을 닫으면 할 일로 내려가 있던 묶음을 끝낸다.
 *
 * <p>"지금 하기" 는 인증 묶음이어도 같은 승인으로 결제 단추를 다시 누르지 않는다. 늘 주문 내역을 먼저 읽고 주문이 없을 때만 새 승인 카드로 간다(두 번 결제 금지).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentTodos implements PaymentTodoStates, ResumedPayments {

    /** "지금 하기" 가 다시 시작할 수 있는 상태다. 이미 다시 시작한 묶음(LOOKUP 등)은 두 번째 누름을 상태 충돌로 막는다. */
    private static final Set<PaymentPhase> RESUMED_WAITING = EnumSet.of(PaymentPhase.LOOKUP, PaymentPhase.REOPENING, PaymentPhase.REAPPROVING);

    /** 실패한 까닭 가운데 사용자가 알면 다음에 할 일이 달라지는 것이다. 나머지는 {@link #OTHER_FAILURE} 로 알린다. */
    private static final Map<String, String> FAILURES = Map.of(
        ErrorCode.HERMES_RUN_TIMEOUT.name(), "시간이 너무 오래 걸려",
        ErrorCode.HERMES_UNAVAILABLE.name(), "비서 서버에 연결하지 못해",
        ErrorCode.PROVIDER_BLOCKED.name(), "AI 모델이 요청을 받지 않아",
        ErrorCode.MODEL_QUOTA_EXHAUSTED.name(), "AI 모델의 사용 한도가 차서");
    private static final String OTHER_FAILURE = "오류가 나서";
    private static final String NOT_STARTED = "비서가 일을 시작하지 못해";
    /** 시간 제한이 지난 까닭이다. */
    static final String OVERDUE = "기다리는 시간이 지나";
    /** 서버가 다시 뜬 까닭이다. */
    static final String RESTARTED = "서비스가 다시 시작돼";
    private static final String RETURNED = " 결제를 이어 가지 못하고 할 일로 돌려 뒀어요.";
    private static final String PRESS = "할 일의 \"지금 하기\" 를 누르면 주문 내역부터 다시 확인해요.";

    private final AppUserRepository users;
    private final ConnectorActionRepository actions;
    private final PaymentFlowCodec codec;
    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskScheduler scheduler;
    private final PaymentFlows flows;
    private final PaymentFollowUps followUps;
    private final FollowUpProgress progress;
    private final PaymentContinuations continuations;
    private final DeployIntake intake;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;


    /**
     * 결제 할 일의 "지금 하기" 다. 할 일로 내려가 있는 묶음만 받고, 주문 내역 읽기를 시작한 뒤 비서를 깨운다.
     *
     * @throws ApiException 남의 할 일이거나 결제 할 일이 아니면 {@code FOLLOW_UP_NOT_FOUND}, 닫혔거나 묶음이 할 일로 내려가 있지 않으면
     * {@code FOLLOW_UP_STATE_CONFLICT}, 맡긴 일이 끝나 이어 갈 수 없으면 {@code PAYMENT_WORK_ENDED},
     * 맡긴 일이 다른 확인을 기다려 바로 시작할 수 없으면 {@code PAYMENT_WORK_WAITING}, 배포 중이면 {@code SERVICE_UPDATING}
     */
    public void resume(Long userId, UUID followUpPublicId) {
        PaymentTodo todo = followUps.paymentOf(userId, followUpPublicId)
            .orElseThrow(() -> new ApiException(ErrorCode.FOLLOW_UP_NOT_FOUND, "follow-up not found"));
        if (!todo.open() || underway(userId, followUpPublicId)) {
            throw conflict();
        }
        // 배포가 끊길 일이 없다고 답한 뒤에는 새 실행을 열지 않는다. 묶음은 할 일로 남는다
        Admission admission = intake.admitFollowUp()
            .orElseThrow(() -> new ApiException(ErrorCode.SERVICE_UPDATING, "service is updating"));
        try (admission) {
            Long rootId = todo.paymentActionId();
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                users.findByIdForUpdate(userId).orElseThrow();
                PaymentRoot locked = flows.lock(rootId).orElseThrow(PaymentTodos::conflict);
                PaymentFlow flow = locked.flow();
                if (!Objects.equals(locked.first().userId(), userId) || flow.phase() != PaymentPhase.DEFERRED
                    || !Objects.equals(flow.followUpId(), todo.id()) || !followUps.isOpen(todo.id())) {
                    throw conflict();
                }
                switch (readiness(rootId, flow)) {
                    case WORK_ENDED -> throw new ApiException(ErrorCode.PAYMENT_WORK_ENDED, "payment work already ended");
                    case WORK_WAITING -> throw new ApiException(ErrorCode.PAYMENT_WORK_WAITING, "payment work is waiting for the user");
                    case READY -> {
                    }
                }
                Instant now = clock.instant();
                flows.seal(locked.first(), flow.resumedLookup(now), now);
                log.info("결제 할 일의 지금 하기로 주문 내역 읽기를 시작 userId={} rootId={} kind={}", userId, rootId, flow.kind());
            });
            continuations.request(rootId, Set.of());
        }
    }


    /** 비서가 이미 진행 중인 할 일인가. 「다르게 하기」 로 시작한 일이 도는 동안 같은 결제를 따로 이어 가지 않게 한다. */
    private boolean underway(Long userId, UUID followUpPublicId) {
        AppUser owner = users.findById(userId).orElseThrow();
        CurrentUser user = new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());
        return !progress.of(user, List.of(followUpPublicId)).isEmpty();
    }


    /**
     * 결제 할 일이 닫혔다. 할 일로 내려가 있던 묶음과 "지금 하기" 로 비서를 기다리는 묶음은 끝내고, 사람이 화면을 쥔 묶음은 할 일과의 연결만
     * 지운다(설계 DECISION36).
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onClosed(FollowUpClosed event) {
        try {
            // 커밋 뒤 단계라 끝난 트랜잭션의 자원이 아직 묶여 있다. 새 트랜잭션으로 연다
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            Boolean ended = template.execute(status -> closeBundle(event));
            if (Boolean.TRUE.equals(ended)) {
                continuations.wake(event.paymentActionId());
            }
        } catch (RuntimeException ex) {
            log.warn("결제 할 일이 닫힌 묶음을 정리하지 못했다 followUpId={} kind={}", event.followUpId(), ex.getClass().getSimpleName());
        }
    }


    private boolean closeBundle(FollowUpClosed event) {
        users.findByIdForUpdate(event.userId()).orElseThrow();
        PaymentRoot locked = flows.lock(event.paymentActionId()).orElse(null);
        if (locked == null || !Objects.equals(locked.first().userId(), event.userId())) {
            return false;
        }
        PaymentFlow flow = locked.flow();
        if (flow.phase().ended() || !Objects.equals(flow.followUpId(), event.followUpId())) {
            return false;
        }
        if (flow.phase() == PaymentPhase.DEFERRED || waitingAssistant(flow)) {
            end(locked, event.done(), clock.instant());
            return true;
        }
        // 사람이 화면이나 새 승인 카드를 쥐고 있다. 그 결과는 묶음이 정하고 할 일과의 연결만 지운다
        codec.seal(locked.first(), flow.withFollowUp(null), locked.first().paymentWaitSince());
        return false;
    }


    /** "지금 하기" 로 이어 간 뒤 비서의 일을 기다리는 묶음인가. 새 승인 카드가 붙었으면 사람 차례다. */
    private static boolean waitingAssistant(PaymentFlow flow) {
        return flow.resumed() && RESUMED_WAITING.contains(flow.phase()) && !(flow.phase() == PaymentPhase.REAPPROVING && flow.reapprovalCard());
    }


    private boolean todoOpen(PaymentFlow flow) {
        return flow.followUpId() != null && followUps.isOpen(flow.followUpId());
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean returnToTodo(Long userId, Long subtaskId, String errorCode) {
        Instant now = clock.instant();
        boolean returned = false;
        for (ConnectorAction first : actions.findPaymentRootsOfSubtask(subtaskId)) {
            PaymentRoot locked = flows.lock(first.id()).filter(root -> waitingAssistant(root.flow())).orElse(null);
            if (locked == null || flows.awaitingPerson(locked, now) || flows.choosing(locked, now) || !todoOpen(locked.flow())) {
                continue;
            }
            flows.redefer(locked, now);
            announce(locked, errorCode == null ? NOT_STARTED : FAILURES.getOrDefault(errorCode, OTHER_FAILURE));
            log.info("이어 가던 실행이 실패한 결제 묶음을 할 일로 돌려 둠 userId={} rootId={} code={}", userId, locked.first().id(), errorCode);
            returned = true;
        }
        return returned;
    }


    /**
     * "지금 하기" 로 이어 간 묶음을 실행의 끝과 상관없이 할 일로 돌리고 대화에 한 번 알린다. 그 뒤로는 기다리던 카드나 질문을 마쳐도 저절로 이어 가지 않기 때문이다. 시간 제한 일정과
     * 기동 정리가 사용자 줄과 묶음 첫 줄을 잠근 트랜잭션에서 부른다.
     *
     * @param cause {@link #OVERDUE} 나 {@link #RESTARTED}
     */
    void returnInterrupted(PaymentRoot locked, String cause, Instant now) {
        boolean open = todoOpen(locked.flow());
        flows.redefer(locked, now);
        if (open) {
            announce(locked, cause);
        }
    }


    /** 할 일로 돌린 까닭과 다음에 할 일을 대화에 남긴다. 다음에 할 일은 할 일의 단추를 정하는 {@link #readiness} 로 골라, 글이 보이지 않는 단추를 누르라고 하지 않게 한다. */
    private void announce(PaymentRoot returned, String cause) {
        flows.postNotice(returned.first(), cause + RETURNED + switch (readiness(returned.first().id(), returned.flow())) {
            case READY -> " " + PRESS;
            // 사람이 마칠 것이 없이 서버가 플러그인을 준비하는 동안에도 이 상태다
            case WORK_WAITING -> " 대화에 남은 카드나 질문이 있으면 먼저 마치고, 없으면 잠시 기다려 주세요. 그 뒤 " + PRESS;
            case WORK_ENDED -> " 맡긴 일이 끝나 이어 갈 수 없어요. 주문 내역을 직접 확인한 뒤 할 일을 닫아 주세요.";
        });
    }


    @Override
    @Transactional(readOnly = true)
    public boolean resuming(Long subtaskId) {
        return actions.findPaymentRootsOfSubtask(subtaskId).stream().map(codec::open).flatMap(Optional::stream)
            .anyMatch(flow -> waitingAssistant(flow) && todoOpen(flow));
    }


    /**
     * 할 일로 내린 묶음의 할 일 닫힘 사건을 놓쳤으면 지금 끝낸다(설계 「할 일 닫힘을 놓친 묶음」). 커밋과 사건 처리 사이에 서버가 내려갔거나 처리가 실패하면 할 일은
     * 닫혔는데 묶음이 {@code DEFERRED} 로 남는다. 할 일이 끝났으면 {@code TODO_DONE}, 하지 않기로 닫았으면 {@code TODO_CLOSED}, 할 일 줄이 없으면 결과 모름으로 닫는다. 할
     * 일이 열려 있으면 기다림 시각만 지금으로 옮겨 다음 점검까지 고르지 않게 한다. 결제는 실행하지 않는다. 시간 제한 일정과 기동 정리가 사용자 줄과 묶음 첫 줄을 잠근
     * 트랜잭션에서 부른다.
     *
     * @return 묶음을 끝냈으면 참. 부르는 쪽이 커밋 뒤 {@link #wake(Long)} 로 하위 작업을 깨운다
     */
    boolean settleMissedClose(PaymentRoot locked, Instant now) {
        PaymentFlow flow = locked.flow();
        if (flow.phase() != PaymentPhase.DEFERRED) {
            return false;
        }
        PaymentTodoProgress progress = followUps.progress(flow.followUpId());
        switch (progress) {
            case OPEN -> {
                codec.seal(locked.first(), flow, now);
                return false;
            }
            case DONE, DROPPED -> end(locked, progress == PaymentTodoProgress.DONE, now);
            case MISSING -> flows.close(locked, false, now);
        }
        log.info("할 일 닫힘을 놓친 결제 묶음을 끝냄 userId={} rootId={} todo={}", locked.first().userId(), locked.first().id(), progress);
        return true;
    }


    /** 할 일이 닫혀 끝난 묶음의 하위 작업을 깨운다. 묶음을 끝낸 트랜잭션이 커밋된 뒤에 부른다. */
    void wake(Long rootId) {
        continuations.wake(rootId);
    }


    /** 할 일이 끝났으면 {@code TODO_DONE}, 사용자가 하지 않기로 닫았으면 {@code TODO_CLOSED} 로 묶음을 끝내고 할 일과의 연결을 지운다. 하지 않기는 결제를 그만뒀다는 뜻이 아니다. */
    private void end(PaymentRoot locked, boolean done, Instant now) {
        flows.revokeRetry(locked);
        PaymentPhase end = done ? PaymentPhase.TODO_DONE : PaymentPhase.TODO_CLOSED;
        PaymentFlow ended = done ? locked.flow().todoDone(now) : locked.flow().todoClosed(now);
        flows.seal(locked.first(), ended.withFollowUp(null), now);
        log.info("결제 할 일이 닫혀 묶음을 끝냄 userId={} rootId={} phase={}", locked.first().userId(), locked.first().id(), end);
    }


    @Override
    @Transactional(readOnly = true)
    public Map<Long, PaymentTodoReadiness> readiness(Collection<Long> paymentActionIds) {
        Map<Long, PaymentTodoReadiness> found = new HashMap<>();
        for (Long rootId : new LinkedHashSet<>(paymentActionIds)) {
            actions.findById(rootId).flatMap(codec::open).filter(flow -> flow.phase() == PaymentPhase.DEFERRED)
                .ifPresent(flow -> found.put(rootId, readiness(rootId, flow)));
        }
        return found;
    }


    @Override
    @Transactional(readOnly = true)
    public Map<Long, Long> running(Collection<Long> paymentActionIds) {
        return actions.findAllById(Set.copyOf(paymentActionIds)).stream()
            .filter(first -> first.conversationId() != null)
            .filter(first -> codec.open(first).filter(flow -> flow.phase() != PaymentPhase.DEFERRED && !flow.phase().ended()).isPresent())
            .collect(Collectors.toMap(ConnectorAction::id, ConnectorAction::conversationId));
    }


    /**
     * 할 일로 내려간 결제를 지금 이어 갈 수 있는가. 할 일 응답과 누른 요청이 함께 써서, 단추가 보이면 눌렀을 때 시작한다. 비서가 대화에서 직접 하던 결제는 새 답으로 이어 가므로 늘
     * 이어 갈 수 있다.
     */
    private PaymentTodoReadiness readiness(Long rootId, PaymentFlow flow) {
        Long subtaskId = flow.scope().subtaskId();
        if (subtaskId == null) {
            return PaymentTodoReadiness.READY;
        }
        if (subtasks.findById(subtaskId).filter(row -> !row.status().terminal()).isEmpty()) {
            return PaymentTodoReadiness.WORK_ENDED;
        }
        return scheduler.startsWithPayment(subtaskId, rootId) ? PaymentTodoReadiness.READY : PaymentTodoReadiness.WORK_WAITING;
    }


    private static ApiException conflict() {
        return new ApiException(ErrorCode.FOLLOW_UP_STATE_CONFLICT, "payment follow-up cannot resume");
    }
}
