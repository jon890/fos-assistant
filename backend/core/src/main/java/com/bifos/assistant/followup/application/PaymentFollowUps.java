package com.bifos.assistant.followup.application;

import com.bifos.assistant.followup.application.dto.PaymentTodo;
import com.bifos.assistant.followup.application.dto.PaymentTodoProgress;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Control Plane 이 결제 넘기기를 나중에 하기로 내릴 때 만드는 결제 할 일과, 결제가 끝나 그 할 일을 닫는 일이다(docs/features/connectors/payment-handoff/design.md
 * 의 「다시 알림 시계와 할 일로 내리기(REQ7, REQ8, PR2)」). {@code connector.payment} 가 사용자 줄과 묶음 첫 줄을 잠근 트랜잭션 안에서 부른다. 결제 묶음은 모른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentFollowUps {

    /** 번호를 붙이기 전 제목의 글자 수 상한이다. 「 (99)」 를 붙여도 칸 길이를 넘지 않게 둔다. */
    static final int BASE_TITLE_MAX = FollowUpService.TITLE_MAX - 6;

    private final FollowUpRepository followUps;


    /**
     * 결제 할 일을 기한 없이 {@code OPEN} 으로 만든다. 같은 제목의 열린 할 일이 있으면 제목 끝에 " (2)" 처럼 번호를 더한다(스펙 DECISION14).
     *
     * @param title 번호를 붙이기 전 제목
     * @param paymentActionId 결제 묶음 첫 줄 번호
     * @return 만든 할 일 번호
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long open(Long userId, Long conversationId, String title, long paymentActionId, Instant now) {
        String base = trim(title);
        for (int n = 1;; n++) {
            String candidate = n == 1 ? base : base + " (" + n + ")";
            String key = FollowUpService.titleKey(candidate);
            if (followUps.findByUserIdAndTitleKeyAndOpenMarker(userId, key, FollowUp.OPEN_MARKER).isEmpty()) {
                FollowUp saved = followUps.saveAndFlush(FollowUp.payment(userId, conversationId, candidate, key, paymentActionId, now));
                log.info("결제 할 일을 만듦 userId={} followUpId={} rootId={}", userId, saved.publicId(), paymentActionId);
                return saved.id();
            }
        }
    }


    /** 그 할 일이 아직 열려 있는가. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isOpen(Long followUpId) {
        return followUps.findById(followUpId).map(row -> row.status() == FollowUpStatus.OPEN).orElse(false);
    }


    /** 그 할 일이 어디까지 왔는가. 줄이 없으면 {@link PaymentTodoProgress#MISSING} 이다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentTodoProgress progress(Long followUpId) {
        if (followUpId == null) {
            return PaymentTodoProgress.MISSING;
        }
        return followUps.findById(followUpId).map(row -> switch (row.status()) {
            case PROPOSED, OPEN -> PaymentTodoProgress.OPEN;
            case DONE -> PaymentTodoProgress.DONE;
            case DROPPED, REJECTED -> PaymentTodoProgress.DROPPED;
        }).orElse(PaymentTodoProgress.MISSING);
    }


    /** 결제가 끝나 열린 결제 할 일을 끝냄으로 닫는다. 이미 닫혔으면 그대로 둔다. 사건은 내지 않는다. 묶음이 이미 끝났기 때문이다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void closeDone(Long followUpId, Instant now) {
        followUps.findByIdForUpdate(followUpId).filter(row -> row.status() == FollowUpStatus.OPEN).ifPresent(row -> {
            row.done(now);
            followUps.saveAndFlush(row);
            log.info("결제가 끝나 결제 할 일을 끝냄으로 닫음 userId={} followUpId={}", row.userId(), row.publicId());
        });
    }


    /** 주인의 결제 할 일이다. 남의 할 일, 없는 할 일, 결제 할 일이 아니면 빈 값이다. */
    @Transactional(readOnly = true)
    public Optional<PaymentTodo> paymentOf(Long userId, UUID publicId) {
        return followUps.findByPublicIdAndUserId(publicId, userId).filter(row -> row.paymentActionId() != null)
            .map(row -> new PaymentTodo(row.id(), row.paymentActionId(), row.status() == FollowUpStatus.OPEN));
    }


    private static String trim(String title) {
        String stripped = title == null ? "" : title.strip().replaceAll("\\s+", " ");
        if (stripped.isEmpty()) {
            stripped = "결제 마치기";
        }
        return stripped.codePointCount(0, stripped.length()) <= BASE_TITLE_MAX ? stripped
            : stripped.substring(0, stripped.offsetByCodePoints(0, BASE_TITLE_MAX));
    }
}
