package com.bifos.assistant.followup.domain;

import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * 사용자 한 사람의 할 일 한 줄이다(ADR-073).
 *
 * <p>상태 전이는 {@code docs/features/proactive/attention/flow.md} 의
 * 「상태」 가 갖는다. 대화와 실행은 지워져도 이 줄을 남기므로 번호로만 둔다. 비서가 스스로 낸 제안은 예외다. 대화를 지울 때
 * 받아들이지 않았거나 거절한 제안은 줄과 본문({@code detailJson})을 함께 지우고, 받아들인 제안은 줄을 남기고 본문만 비운다. 먼저 살펴보기의
 * 제안({@link #suggested})은 중복 열쇠({@code dedupeKey})로, 대화 중 낸 제안은 본문의 {@code proposal} 로 알아본다(ADR-20261101 / proactive-suggestion).
 *
 * <p>유일 제약을 엔티티에도 선언한다. 테스트는 엔티티로 스키마를 만들므로, 선언하지 않으면 같은 제목이 동시에 열릴 때의 처리가
 * 테스트에서 돌지 않는다.
 */
@Entity
@Table(
    name = "follow_up",
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_follow_up_public_id", columnNames = "public_id"),
        @UniqueConstraint(
            name = "uk_follow_up_open_title",
            columnNames = {"user_id", "title_key", "open_marker"}),
        @UniqueConstraint(name = "uk_follow_up_user_dedupe", columnNames = {"user_id", "dedupe_key"})
    })
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FollowUp {

    /** 열린 줄의 {@code openMarker} 값이다. 끝난 줄은 비워 유일 제약에 걸리지 않게 한다. */
    public static final int OPEN_MARKER = 1;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** API 와 화면에 쓰는 번호다. 넣을 때 Hibernate 가 v7 을 채운다. */
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "public_id", nullable = false, updatable = false, columnDefinition = "BINARY(16)")
    private UUID publicId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 연결한 대화다. 직접 더할 때 고르지 않았으면 비어 있다. */
    @Column(name = "conversation_id")
    private Long conversationId;

    /** 제안했거나 사용자가 시켜 바로 만든 실행이다. 사람이 화면에서 직접 더했으면 비어 있다. */
    @Column(name = "proposed_by_execution_id")
    private Long proposedByExecutionId;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    /** 정규화한 제목의 SHA-256 16진수다. */
    @Column(name = "title_key", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    private String titleKey;

    @Column(name = "due_at")
    private Instant dueAt;

    @Column(name = "waiting", nullable = false)
    private boolean waiting;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private FollowUpStatus status;

    /** 열린 줄만 {@link #OPEN_MARKER} 이고 끝난 줄은 비어 있다. 유일 제약에만 쓴다. 유일 제약은 빈 값을 서로 다르다고 보므로 끝난 줄은 걸리지 않는다. */
    @Column(name = "open_marker", columnDefinition = "TINYINT")
    private Integer openMarker;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** 받아들이거나 직접 더한 시각이다. */
    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    /**
     * 시작 글과 시작 표시, 비서가 스스로 낸 제안의 카드 글이다({@link StartDetail}). 사용자 데이터 key 로 암호화한 JSON 이고 {@code detailKeyId}
     * 가 비면 평문이다. 시작할 글이 없는 할 일이면 비어 있다.
     */
    @Column(name = "detail_json", columnDefinition = "LONGTEXT")
    private String detailJson;

    @Column(name = "detail_key_id")
    private Long detailKeyId;

    /**
     * 같은 실행의 같은 결과 항목을 다시 받아도 제안이 하나이게 하는 서버 계산 열쇠다. 비어 있으면 열쇠가 없다. 모델이 정한 주제 값은 넣지 않아 날짜를
     * 넘는 중복은 막지 않는다.
     */
    @Column(name = "dedupe_key", length = 64, columnDefinition = "CHAR(64)")
    private String dedupeKey;

    /** 받아들이지 않은 제안이 지금 화면에서 빠지는 시각이다. 받아들이면 비운다. */
    @Column(name = "expires_at")
    private Instant expiresAt;

    /**
     * 결제 할 일이면 그 결제 묶음 첫 줄 번호다(docs/features/connectors/payment-handoff/design.md 의 DECISION9). 그 밖의 할 일은 비어 있다.
     * 대화 정리가 승인 줄의 본문만 지우고 줄을 남기므로 외래 키 없이 색인만 둔다.
     */
    @Column(name = "payment_action_id")
    private Long paymentActionId;


    /** 에이전트가 제안한 할 일이다. 사람이 받아들이기 전까지 {@code PROPOSED} 다. */
    public static FollowUp proposed(
        Long userId,
        Long conversationId,
        Long executionId,
        String title,
        String titleKey,
        Instant dueAt,
        boolean waiting,
        Instant now) {
        FollowUp followUp = started(userId, conversationId, title, titleKey, dueAt, waiting, now);
        followUp.proposedByExecutionId = executionId;
        followUp.status = FollowUpStatus.PROPOSED;
        return followUp;
    }


    /**
     * 먼저 살펴보기가 낸 제안이다. {@link #proposed} 와 같은 {@code PROPOSED} 줄에 중복 열쇠와 만료 시각을 더한다. 카드 글과 시작 글은 줄을
     * 넣은 뒤 {@link #keepStart} 로 적는다.
     */
    public static FollowUp suggested(
        Long userId,
        Long conversationId,
        Long executionId,
        String title,
        String titleKey,
        String dedupeKey,
        Instant expiresAt,
        Instant now) {
        FollowUp followUp = proposed(userId, conversationId, executionId, title, titleKey, null, false, now);
        followUp.dedupeKey = dedupeKey;
        followUp.expiresAt = expiresAt == null ? null : expiresAt.truncatedTo(ChronoUnit.MICROS);
        return followUp;
    }


    /** 사람이 직접 더한 할 일이다. 바로 {@code OPEN} 이고 받아들인 시각이 만든 시각이다. */
    public static FollowUp opened(
        Long userId,
        Long conversationId,
        String title,
        String titleKey,
        Instant dueAt,
        boolean waiting,
        Instant now) {
        FollowUp followUp = started(userId, conversationId, title, titleKey, dueAt, waiting, now);
        followUp.status = FollowUpStatus.OPEN;
        followUp.acceptedAt = now;
        return followUp;
    }


    /**
     * 사용자가 대화나 예약 작업 지시문에서 직접 시켜 에이전트가 바로 만든 할 일이다(서비스 개념 스펙 REQ11). 사람이 더한 것처럼 바로
     * {@code OPEN} 이고, 만든 실행을 남겨 한 실행의 상한과 판단 피드백에 쓴다.
     */
    public static FollowUp openedByAgent(
        Long userId,
        Long conversationId,
        Long executionId,
        String title,
        String titleKey,
        Instant dueAt,
        boolean waiting,
        Instant now) {
        FollowUp followUp = opened(userId, conversationId, title, titleKey, dueAt, waiting, now);
        followUp.proposedByExecutionId = executionId;
        return followUp;
    }


    /**
     * 결제 넘기기를 나중에 하기로 내려 Control Plane 이 만든 결제 할 일이다. 바로 {@code OPEN} 이고 기한이 없다(docs/features/connectors/payment-handoff/design.md
     * 의 「다시 알림 시계와 할 일로 내리기(REQ7, REQ8, PR2)」).
     *
     * @param paymentActionId 결제 묶음 첫 줄 번호
     */
    public static FollowUp payment(Long userId, Long conversationId, String title, String titleKey, long paymentActionId, Instant now) {
        FollowUp followUp = opened(userId, conversationId, title, titleKey, null, false, now);
        followUp.paymentActionId = paymentActionId;
        return followUp;
    }


    private static FollowUp started(
        Long userId,
        Long conversationId,
        String title,
        String titleKey,
        Instant dueAt,
        boolean waiting,
        Instant now) {
        FollowUp followUp = new FollowUp();
        followUp.userId = userId;
        followUp.conversationId = conversationId;
        followUp.title = title;
        followUp.titleKey = titleKey;
        followUp.dueAt = dueAt;
        followUp.waiting = waiting;
        followUp.openMarker = OPEN_MARKER;
        followUp.createdAt = now;
        followUp.updatedAt = now;
        return followUp;
    }


    /** 제안을 받아들였다. */
    public void accept(Instant now) {
        require(FollowUpStatus.PROPOSED);
        this.status = FollowUpStatus.OPEN;
        this.expiresAt = null;
        this.acceptedAt = now;
        this.updatedAt = now;
    }


    /**
     * 대화에서 시작했다고 잘못 내린 제안을 다시 띄운다. 비서가 이미 끝냈어도 되돌린다. 본문은 그대로 둔다.
     *
     * @param expiresAt 다시 띄운 제안이 화면에서 빠질 시각. 만료가 없는 제안이면 null
     */
    public void proposeAgain(Instant expiresAt, Instant now) {
        require(FollowUpStatus.OPEN, FollowUpStatus.DONE);
        this.status = FollowUpStatus.PROPOSED;
        this.openMarker = OPEN_MARKER;
        this.expiresAt = expiresAt == null ? null : expiresAt.truncatedTo(ChronoUnit.MICROS);
        this.acceptedAt = null;
        this.closedAt = null;
        this.updatedAt = now;
    }


    /** 제안을 거절했다. */
    public void reject(Instant now) {
        require(FollowUpStatus.PROPOSED);
        close(FollowUpStatus.REJECTED, now);
    }


    /** 끝냈다. */
    public void done(Instant now) {
        require(FollowUpStatus.OPEN);
        close(FollowUpStatus.DONE, now);
    }


    /** 그만두었다. */
    public void drop(Instant now) {
        require(FollowUpStatus.OPEN);
        close(FollowUpStatus.DROPPED, now);
    }


    /** 제목, 기한, 기다리는 중을 고친다. 끝나지 않은 줄만 고친다. */
    public void revise(String title, String titleKey, Instant dueAt, boolean waiting, Instant now) {
        require(FollowUpStatus.PROPOSED, FollowUpStatus.OPEN);
        this.title = title;
        this.titleKey = titleKey;
        this.dueAt = dueAt;
        this.waiting = waiting;
        this.updatedAt = now;
    }


    /** 받아들이지 않은 제안이 화면에서 빠질 시각을 지났는가. 받아들인 줄과 끝난 줄은 만료되지 않는다. */
    public boolean expiredAt(Instant now) {
        return status == FollowUpStatus.PROPOSED && expiresAt != null && !expiresAt.isAfter(now);
    }


    /**
     * 만료된 제안을 열린 줄에서 뺀다. 상태는 그대로 {@code PROPOSED} 이고 {@code open_marker} 만 비워, 같은 제목의 새 제안이 유일 제약에
     * 막히지 않게 한다. 화면에는 만료로 이미 보이지 않는다.
     */
    public void releaseExpired(Instant now) {
        if (!expiredAt(now)) {
            throw new IllegalStateException("only an expired proposal can be released");
        }
        this.openMarker = null;
        this.updatedAt = now;
    }


    /** 본문을 지운다. 대화를 지울 때 받아들인 줄의 제안 본문을 비우려고 쓴다. 줄은 남는다. */
    public void clearDetail() {
        this.detailJson = null;
        this.detailKeyId = null;
    }


    /** 시작 글과 시작 표시의 암호문을 적는다. 결제 할 일에는 적지 않는다. */
    public void keepStart(String detail, Long keyId) {
        if (paymentActionId != null) {
            throw new IllegalStateException("this follow-up cannot hold a start text");
        }
        this.detailJson = detail;
        this.detailKeyId = keyId;
    }


    /** 시작 글을 담은 줄인가. 결제 할 일의 「지금 하기」 는 결제 카드를 다시 띄우는 다른 일이다. */
    public boolean mayStart() {
        return detailJson != null && paymentActionId == null;
    }


    /** 에이전트가 제안했거나 바로 만든 줄인가. */
    public boolean proposedByAgent() {
        return proposedByExecutionId != null;
    }


    private void close(FollowUpStatus closed, Instant now) {
        this.status = closed;
        this.openMarker = null;
        this.closedAt = now;
        this.updatedAt = now;
    }


    private void require(FollowUpStatus... expected) {
        if (!Arrays.asList(expected).contains(status)) {
            throw new IllegalStateException(
                "follow-up must be one of " + Arrays.toString(expected) + " but is " + status);
        }
    }
}
