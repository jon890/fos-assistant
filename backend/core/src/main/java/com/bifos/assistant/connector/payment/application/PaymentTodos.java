package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.payment.domain.PaymentEntry;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentKind;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentRoot;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.followup.application.PaymentFollowUps;
import com.bifos.assistant.followup.application.dto.PaymentTodo;
import com.bifos.assistant.followup.application.dto.FollowUpClosed;
import com.bifos.assistant.followup.application.port.PaymentTodoStates;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결제 할 일과 결제 묶음을 잇는다(스펙 REQ8, 설계 「다시 알림 시계와 할 일로 내리기(REQ7, REQ8, PR2)」). 할 일의 "지금 하기" 는 묶음을 주문 내역 읽기부터 다시 시작하고, 사람이 할
 * 일을 끝냄이나 그만둠으로 닫으면 할 일로 내려가 있던 묶음을 끝낸다.
 *
 * <p>"지금 하기" 는 인증 묶음이어도 같은 승인으로 결제 단추를 다시 누르지 않는다. 늘 주문 내역을 먼저 읽고 주문이 없을 때만 새 승인 카드로 간다(두 번 결제 금지).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentTodos implements PaymentTodoStates {

    /** "지금 하기" 가 다시 시작할 수 있는 상태다. 이미 다시 시작한 묶음(LOOKUP 등)은 두 번째 누름을 상태 충돌로 막는다. */
    private static final Set<PaymentPhase> RESUMED_WAITING = EnumSet.of(PaymentPhase.LOOKUP, PaymentPhase.REOPENING, PaymentPhase.REAPPROVING);

    private final AppUserRepository users;
    private final ConnectorActionRepository actions;
    private final PaymentFlowCodec codec;
    private final PaymentFlows flows;
    private final PaymentFollowUps followUps;
    private final PaymentContinuations continuations;
    private final DeployIntake intake;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;


    /**
     * 결제 할 일의 "지금 하기" 다. 할 일로 내려가 있는 묶음만 받고, 주문 내역 읽기를 시작한 뒤 비서를 깨운다.
     *
     * @throws ApiException 남의 할 일이거나 결제 할 일이 아니면 {@code FOLLOW_UP_NOT_FOUND}, 닫혔거나 묶음이 할 일로 내려가 있지 않으면
     * {@code FOLLOW_UP_STATE_CONFLICT}, 배포 중이면 {@code SERVICE_UPDATING}
     */
    public void resume(Long userId, UUID followUpPublicId) {
        PaymentTodo todo = followUps.paymentOf(userId, followUpPublicId)
            .orElseThrow(() -> new ApiException(ErrorCode.FOLLOW_UP_NOT_FOUND, "follow-up not found"));
        if (!todo.open()) {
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
                Instant now = clock.instant();
                Set<PaymentOrderReport.Source> sources = flow.kind() == PaymentKind.AUTH
                    ? EnumSet.of(PaymentOrderReport.Source.PAYMENTS, PaymentOrderReport.Source.ORDERS)
                    : EnumSet.of(PaymentOrderReport.Source.ORDERS);
                // 같은 승인으로 다시 누르지 않으므로 다시 누르기 창은 늘 닫힌 것으로 둔다
                flows.seal(locked.first(), flow.resumedLookup(new PaymentFlow.Lookup(UUID.randomUUID(), sources, PaymentEntry.RESUME, now, false)), now);
                log.info("결제 할 일의 지금 하기로 주문 내역 읽기를 시작 userId={} rootId={} kind={}", userId, rootId, flow.kind());
            });
            continuations.request(rootId, Set.of());
        }
    }


    /**
     * 사람이 결제 할 일을 끝냄이나 그만둠으로 닫았다. 할 일로 내려가 있던 묶음과 "지금 하기" 로 비서를 기다리는 묶음은 끝내고, 사람이 화면을 쥔 묶음은 할 일과의 연결만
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
        Instant now = clock.instant();
        PaymentPhase end = event.done() ? PaymentPhase.TODO_DONE : PaymentPhase.STOPPED;
        boolean waiting = flow.phase() == PaymentPhase.DEFERRED
            || flow.resumed() && RESUMED_WAITING.contains(flow.phase()) && !(flow.phase() == PaymentPhase.REAPPROVING && flow.reapprovalCard());
        if (waiting) {
            flows.seal(locked.first(), flow.withPhase(end).withFollowUp(null), now);
            log.info("결제 할 일이 닫혀 묶음을 끝냄 userId={} rootId={} phase={}", event.userId(), locked.first().id(), end);
            return true;
        }
        // 사람이 화면이나 새 승인 카드를 쥐고 있다. 그 결과는 묶음이 정하고 할 일과의 연결만 지운다
        codec.seal(locked.first(), flow.withFollowUp(null), locked.first().paymentWaitSince());
        return false;
    }


    @Override
    @Transactional(readOnly = true)
    public Set<Long> resumable(Collection<Long> paymentActionIds) {
        return new LinkedHashSet<>(paymentActionIds).stream().filter(Objects::nonNull)
            .filter(rootId -> actions.findById(rootId).flatMap(codec::open).map(flow -> flow.phase() == PaymentPhase.DEFERRED).orElse(false))
            .collect(Collectors.toSet());
    }


    private static ApiException conflict() {
        return new ApiException(ErrorCode.FOLLOW_UP_STATE_CONFLICT, "payment follow-up cannot resume");
    }
}
