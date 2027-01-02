package com.bifos.assistant.followup.application;

import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.followup.application.dto.ClosedPayment;
import com.bifos.assistant.followup.application.dto.FollowUpFinish;
import com.bifos.assistant.followup.application.dto.FollowUpMatch;
import com.bifos.assistant.followup.application.dto.FollowUpPatch;
import com.bifos.assistant.followup.application.dto.FollowUpProposalOutcome;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.application.dto.PaymentFollowUpReadiness;
import com.bifos.assistant.followup.application.port.ClosedPaymentFacts;
import com.bifos.assistant.followup.application.port.ScheduledStartTexts;
import com.bifos.assistant.followup.application.service.FollowUpAnswerFinishes;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.StartDetail;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.FollowUpStartDetails;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사용자가 직접 시킨 할 일을 에이전트가 바로 만들고 끝낸다(서비스 개념 스펙 REQ11, REQ12). 사용자가 시킨 실행인지는 부르는 쪽(mcp)이
 * 판정하고, 여기서는 요청자 자신의 줄만 다룬다.
 *
 * <p>제목은 로그에 남기지 않는다.
 */
@Slf4j
@Service
public class FollowUpAgentRequests {

    /** 한 실행이 바로 만들 수 있는 할 일의 상한이다. 바깥 글에 숨은 지시가 할 일을 끝없이 만들지 못하게 한다. */
    static final int MAX_DIRECT_PER_EXECUTION = 10;

    private final FollowUpRepository followUps;
    private final FollowUpService service;
    private final AppUserRepository users;
    private final DecisionFeedbackRecorder feedback;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final ScheduledStartTexts startTexts;
    private final FollowUpStartDetails startDetails;
    private final FollowUpChatStarts chatStarts;
    private final FollowUpAnswerFinishes finishes;
    /** 구현이 없는 검사 문맥에서는 비어 있다. */
    private final ObjectProvider<ClosedPaymentFacts> closedPayments;


    // 생성자를 직접 쓴다. 저장만 감싸는 트랜잭션을 여기서 만든다.
    public FollowUpAgentRequests(
        FollowUpRepository followUps,
        FollowUpService service,
        AppUserRepository users,
        DecisionFeedbackRecorder feedback,
        PlatformTransactionManager transactionManager,
        Clock clock,
        ScheduledStartTexts startTexts,
        FollowUpStartDetails startDetails,
        FollowUpChatStarts chatStarts,
        FollowUpAnswerFinishes finishes,
        ObjectProvider<ClosedPaymentFacts> closedPayments) {
        this.followUps = followUps;
        this.service = service;
        this.users = users;
        this.feedback = feedback;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.startTexts = startTexts;
        this.startDetails = startDetails;
        this.chatStarts = chatStarts;
        this.finishes = finishes;
        this.closedPayments = closedPayments;
    }


    /**
     * 바로 챙기는 {@code OPEN} 줄을 만든다. 같은 제목의 제안이 있으면 받아들이고, 이미 챙기는 줄이면 새로 만들지 않는다.
     *
     * <p>제안의 억제 규칙(거절한 제목, 대화의 제안 상한)은 쓰지 않는다. 사용자가 직접 시킨 일이다. 한 실행의 상한은 사용자 줄을 잠가
     * 동시 호출에서도 지킨다. 같은 제목이 동시에 열려 유일 제약에
     * 걸리면 트랜잭션 밖에서 다시 읽는다.
     *
     * <p>예약 발화의 실행이면 그 실행이 처음 만들었거나 받아들인 줄 하나에만 예약 작업의 시작 글을 붙인다(docs/features/connectors/card-statement/design.md 의 「할 일에서 시작하기」).
     *
     * @param executionId 만든 origin 실행의 번호
     */
    public FollowUpProposalOutcome openNow(
        CurrentUser owner, Long conversationId, Long executionId, String title, Instant dueAt, boolean waiting) {
        String stripped = FollowUpService.requireTitle(title);
        String key = FollowUpService.titleKey(stripped);
        Instant now = clock.instant();
        Optional<String> startText = startTexts.ofExecution(executionId);
        FollowUpProposalOutcome outcome;
        try {
            outcome = transactions.execute(status -> {
                // 사용자 줄을 잠가 한 실행의 건수 확인과 삽입을 차례로 한다. 서로 다른 제목을 나란히 적어도 상한을 넘지 않는다.
                users.findByIdForUpdate(owner.id());
                return existing(owner, executionId, key, dueAt, waiting, now, startText)
                    .orElseGet(() -> create(owner, conversationId, executionId, stripped, key, dueAt, waiting, now, startText));
            });
        } catch (DataIntegrityViolationException | PessimisticLockingFailureException ex) {
            // 같은 제목이 동시에 열렸다. 먼저 저장된 줄이 있을 때만 그 줄로 답한다.
            outcome = transactions.execute(status -> existing(owner, executionId, key, dueAt, waiting, now, startText).orElseThrow(() -> ex));
        }
        log.info("follow-up direct open userId={} executionId={} outcome={}", owner.id(), executionId, outcome);
        return outcome;
    }


    /** 상한 안이면 바로 챙기는 줄을 만든다. 사용자 줄을 잠근 트랜잭션 안에서 부른다. */
    private FollowUpProposalOutcome create(
        CurrentUser owner, Long conversationId, Long executionId, String title, String key, Instant dueAt, boolean waiting,
        Instant now, Optional<String> startText) {
        long made = followUps.countByProposedByExecutionId(executionId);
        if (made >= MAX_DIRECT_PER_EXECUTION) {
            return FollowUpProposalOutcome.TOO_MANY_IN_RUN;
        }
        FollowUp saved = followUps.saveAndFlush(
            FollowUp.openedByAgent(owner.id(), conversationId, executionId, title, key, dueAt, waiting, now));
        attachOnce(saved, executionId, startText);
        feedback.record(FollowUpService.feedbackOf(saved, FeedbackEventType.SURFACED, FeedbackActor.AGENT, now));
        feedback.record(
            FollowUpService.feedbackOf(saved, FeedbackEventType.ACCEPTED, FeedbackActor.USER, now).reason("USER_REQUESTED"));
        return FollowUpProposalOutcome.OPENED;
    }


    /**
     * 같은 제목의 열린 줄이 있으면 제안은 받아들이고 그 결과를 낸다. 받아들인 줄에는 이번에 시킨 기한과 기다림, 예약 작업의 시작 글을 적는다. 주지 않은 값은 제안의 것을 남긴다. 트랜잭션 안에서
     * 부른다.
     */
    private Optional<FollowUpProposalOutcome> existing(
        CurrentUser owner, Long executionId, String key, Instant dueAt, boolean waiting, Instant now, Optional<String> startText) {
        return service.acceptOpenTitle(owner, key, now).map(accepted -> {
            if (!accepted) {
                return FollowUpProposalOutcome.DUPLICATE;
            }
            FollowUp row = followUps.findByUserIdAndTitleKeyAndOpenMarker(owner.id(), key, FollowUp.OPEN_MARKER).orElseThrow();
            row.revise(row.title(), key, dueAt == null ? row.dueAt() : dueAt, waiting || row.waiting(), now);
            attachOnce(row, executionId, startText);
            followUps.saveAndFlush(row);
            return FollowUpProposalOutcome.OPENED;
        });
    }


    /** 예약 작업의 시작 글을 붙인다. 그 글은 할 일 하나를 위한 것이라, 이 실행이 이미 다른 줄에 붙였으면 붙이지 않는다. */
    private void attachOnce(FollowUp row, Long executionId, Optional<String> startText) {
        if (startText.isEmpty() || followUps.findStartableTouchedBy(row.userId(), executionId).stream().map(startDetails::read)
            .anyMatch(detail -> detail.filter(kept -> executionId.equals(kept.attachedBy())).isPresent())) {
            return;
        }
        startDetails.write(row, StartDetail.of(startText.get(), executionId));
    }


    /** 요청자가 챙기는({@code OPEN}) 할 일이다. 받아들이지 않은 제안은 내지 않는다. */
    public List<FollowUpSnapshot> openOf(CurrentUser user) {
        return service.list(user).stream().filter(row -> row.status() == FollowUpStatus.OPEN).toList();
    }


    /**
     * 끝내 달라고 한 할 일을 번호로 찾는다. 챙기는 줄에서 못 찾았을 때만 받아들이지 않은 제안을 본다. 남의 줄은 없는 것과 같다. {@code ref} 가 번호가 아니면 고르지 않고 챙기는
     * 줄과 받아들이지 않은 제안을 모두 낸다. 어느 것인지는 모델이 그 목록을 보고 정한다.
     */
    public FollowUpMatch locate(CurrentUser user, String ref) {
        Optional<UUID> id = uuid(ref.strip());
        if (id.isEmpty()) {
            List<FollowUpSnapshot> rows = service.list(user);
            return new FollowUpMatch(rows.isEmpty() ? FollowUpMatch.Status.NOT_FOUND : FollowUpMatch.Status.ID_REQUIRED, rows);
        }
        return service.list(user).stream().filter(row -> row.publicId().equals(id.get())).findFirst()
            .map(row -> new FollowUpMatch(row.status() == FollowUpStatus.OPEN ? FollowUpMatch.Status.ONE : FollowUpMatch.Status.NOT_ACCEPTED, List.of(row)))
            .orElseGet(() -> new FollowUpMatch(FollowUpMatch.Status.NOT_FOUND, List.of()));
    }


    /** 단추나 대화에서 맡겼고 아직 비서가 시작한 일로 고치거나 끝낼 수 있는가. 단추로 고치기만 했으면 옛 대화 시작으로 대신하지 않는다. */
    public boolean startedByAssistant(CurrentUser user, Long conversationId, Long executionId, UUID publicId) {
        return followUps.findByPublicIdAndUserId(publicId, user.id()).flatMap(startDetails::read).map(StartDetail::started)
            .map(started -> !started.requiresCompletionConfirmation()
                || finishes.continuesRevisedStart(user.id(), conversationId, executionId, publicId, started))
            .orElseGet(() -> chatStarts.startedIn(user.id(), conversationId, publicId));
    }


    /** 결제 할 일인가. 결제가 됐는지는 서버가 주문 내역으로 확인하므로 비서가 마쳤다는 말만으로 끝내지 않는다. */
    public boolean payment(CurrentUser user, UUID publicId) {
        return paymentActionOf(user, publicId).isPresent();
    }


    /** 결제 할 일에 대한 안내에 쓸 상태다. 남의 할 일이나 보통 할 일은 비어 있고, 결제 상태를 가리지 못하면 state 는 null 이다. */
    public Optional<PaymentFollowUpReadiness> paymentReadiness(CurrentUser user, UUID publicId) {
        return followUps.findByPublicIdAndUserId(publicId, user.id()).filter(row -> row.paymentActionId() != null).map(row -> {
            try {
                return service.paymentReadiness(row);
            } catch (RuntimeException ex) {
                log.warn("결제 할 일을 이어 갈 수 있는지 읽지 못했다 userId={} kind={}", user.id(), ex.getClass().getSimpleName());
                return new PaymentFollowUpReadiness(null);
            }
        });
    }


    private Optional<Long> paymentActionOf(CurrentUser user, UUID publicId) {
        return followUps.findByPublicIdAndUserId(publicId, user.id()).map(FollowUp::paymentActionId);
    }


    /** 닫은 구매와 남은 다른 구매의 사실이다. 할 일은 이미 닫혔으므로 읽지 못해도 닫은 결과를 그대로 낸다. */
    private ClosedPayment closedPayment(CurrentUser user, Long paymentActionId) {
        ClosedPaymentFacts facts = closedPayments.getIfAvailable();
        try {
            return facts == null ? null : facts.of(user.id(), paymentActionId).orElse(null);
        } catch (RuntimeException ex) {
            log.warn("닫은 결제의 사실을 읽지 못했다 userId={} kind={}", user.id(), ex.getClass().getSimpleName());
            return null;
        }
    }


    /** 챙기는 할 일의 제목이나 기한을 고친다. 그 사이 닫혔거나 같은 제목의 다른 할 일이 열려 있으면 비어 있다. */
    public Optional<FollowUpSnapshot> revise(CurrentUser user, UUID publicId, FollowUpPatch patch) {
        try {
            return Optional.of(service.update(user, publicId, patch));
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.FOLLOW_UP_NOT_FOUND && ex.code() != ErrorCode.FOLLOW_UP_STATE_CONFLICT) {
                throw ex;
            }
            return Optional.empty();
        }
    }


    /**
     * 챙기는 할 일 하나를 끝낸다. 찾기는 {@link #locate} 다. 번호가 아니면 바꾸지 않고 고를 목록을 낸다. 결제 할 일은 비서의 판단과 상관없이 하지 않기로 닫아 결제했는지 모른다고 남긴다(결제 넘기기
     * 설계 DECISION51).
     */
    public FollowUpFinish finish(CurrentUser user, String ref, Long executionId, FollowUpFinish.Source source) {
        FollowUpMatch found = locate(user, ref);
        if (found.status() == FollowUpMatch.Status.ID_REQUIRED) {
            return new FollowUpFinish(FollowUpFinish.Status.ID_REQUIRED, found.matches());
        }
        if (found.status() != FollowUpMatch.Status.ONE) {
            return new FollowUpFinish(found.status() == FollowUpMatch.Status.NOT_ACCEPTED
                ? FollowUpFinish.Status.NOT_ACCEPTED
                : FollowUpFinish.Status.NOT_FOUND, List.of());
        }
        try {
            UUID id = found.matches().getFirst().publicId();
            Long paymentActionId = paymentActionOf(user, id).orElse(null);
            if (paymentActionId != null) {
                FollowUpSnapshot closed = service.drop(user, id);
                // 할 일이 닫힌 사건이 묶음을 끝낸 뒤라 끝난 구매로 읽힌다
                return new FollowUpFinish(FollowUpFinish.Status.CLOSED, List.of(closed), closedPayment(user, paymentActionId));
            }
            if (source == FollowUpFinish.Source.USER_STATEMENT) {
                return new FollowUpFinish(FollowUpFinish.Status.DONE, List.of(service.done(user, id)));
            }
            FollowUpFinish.Status result = finishes.request(user.id(), executionId, id, source);
            return new FollowUpFinish(result, result == FollowUpFinish.Status.NOT_FOUND || result == FollowUpFinish.Status.CONFIRMATION_REQUIRED
                ? List.of() : found.matches());
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.FOLLOW_UP_NOT_FOUND && ex.code() != ErrorCode.FOLLOW_UP_STATE_CONFLICT) {
                throw ex;
            }
            // 찾은 뒤 그 사이에 화면에서 끝냈거나 지웠다.
            return new FollowUpFinish(FollowUpFinish.Status.NOT_FOUND, List.of());
        }
    }


    /** 그 할 일들 가운데 {@code ref} 번호의 것이 이미 끝났거나 지워졌는가. 번호가 아니면 그 할 일들이 모두 그런지 본다. */
    public boolean closedAmong(CurrentUser user, Set<String> publicIds, String ref) {
        Set<UUID> open = followUps.findByUserIdAndPublicIdIn(user.id(), publicIds.stream().map(UUID::fromString).toList()).stream()
            .filter(row -> row.status().open()).map(FollowUp::publicId).collect(Collectors.toSet());
        return uuid(ref.strip()).map(id -> publicIds.contains(id.toString()) && !open.contains(id))
            .orElseGet(() -> !publicIds.isEmpty() && open.isEmpty());
    }


    private static Optional<UUID> uuid(String text) {
        try {
            return Optional.of(UUID.fromString(text));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}
