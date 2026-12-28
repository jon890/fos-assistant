package com.bifos.assistant.connector.offer.domain;

import java.util.Objects;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.shared.domain.CreatedAtEntity;
import org.hibernate.annotations.ColumnDefault;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * 상품 고르기 카드 한 장이다(docs/features/connectors/purchase-flow/design.md 의 「PR3 상품 고르기 카드」).
 *
 * <p>칸의 뜻은 {@code backend/docs/data-schema.md} 의 「product_offer」 가 갖는다. 카드 원문은 사용자의 지난 구매가를 담을 수 있어 늘 봉인해
 * 둔다. 상태는 대개 {@code OPEN} 에서 한 번 바뀐다. 예외는 둘이다. 하위 작업을 그만두거나 다시 할 때의 정리는 수명이 지난 {@code OPEN},
 * {@code EXPIRED}, 승인 줄이 없는 {@code CHOSEN} 도 {@code CANCELLED} 로 끝낸다({@link #closeForStop}). 다시 찾기는 수명이 지난 {@code OPEN},
 * {@code EXPIRED}, 수명이 지난 구매 승인 카드의 {@code CHOSEN} 을 {@code RETRIED} 로 바꾼다({@link #retry}). 바꾸는 쪽은 줄을 잠그고 읽는다.
 */
@Entity
@Table(
    name = "product_offer",
    indexes = @Index(name = "idx_product_offer_user", columnList = "user_id"),
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_product_offer_public_id", columnNames = "public_id"),
        @UniqueConstraint(name = "uk_product_offer_dedupe_key", columnNames = "dedupe_key")
    })
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ProductOffer extends CreatedAtEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "public_id", nullable = false, updatable = false, columnDefinition = "BINARY(16)")
    private UUID publicId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "conversation_id", nullable = false)
    private Long conversationId;

    @Column(name = "origin_execution_id", nullable = false)
    private Long originExecutionId;

    @Column(name = "connector_id", nullable = false, length = 64)
    private String connectorId;

    @Column(name = "last_choice", nullable = false, updatable = false)
    @ColumnDefault("false")
    private boolean lastChoice;

    @Column(name = "binding_id")
    private Long bindingId;

    @Column(name = "dedupe_key", nullable = false, length = 64)
    private String dedupeKey;

    /** 봉인한 카드 원문이다. 줄 번호가 있어야 봉인할 수 있어 저장한 뒤 {@link #seal} 로 채운다. 그 전에는 빈 글이다 */
    @Column(name = "snapshot", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String sealedSnapshot;

    @Column(name = "snapshot_key_id", nullable = false)
    private Long snapshotKeyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private OfferStatus status;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    /** 고른 값의 JSON 이다. 판매처 번호, 옵션 글, 수량, 서버가 계산한 예상 합계를 담는다 */
    @Column(name = "choice", length = 4096)
    private String choice;

    @Column(name = "checkout_draft", columnDefinition = "MEDIUMTEXT")
    private String sealedCheckoutDraft;

    @Column(name = "checkout_draft_key_id")
    private Long checkoutDraftKeyId;

    @Column(name = "action_id")
    private Long actionId;


    public static ProductOffer open(Long userId, Long conversationId, Long originExecutionId, String connectorId, Long bindingId,
        String dedupeKey, Instant expiresAt) {
        var offer = new ProductOffer();
        offer.userId = userId;
        offer.conversationId = conversationId;
        offer.originExecutionId = originExecutionId;
        offer.connectorId = connectorId;
        offer.bindingId = bindingId;
        offer.dedupeKey = dedupeKey;
        offer.sealedSnapshot = "";
        // 봉인 전 자리값이다. 같은 트랜잭션에서 {@link #seal} 이 실제 key 번호로 바꾼다.
        offer.snapshotKeyId = 0L;
        offer.status = OfferStatus.OPEN;
        offer.expiresAt = expiresAt;
        return offer;
    }


    public static ProductOffer forChoice(Long userId, Long conversationId, Long executionId, String connectorId, Long bindingId,
        String key, Instant expiry) {
        var row = open(userId, conversationId, executionId, connectorId, bindingId, key, expiry);
        row.lastChoice = true;
        return row;
    }


    public void seal(String sealed, Long keyId) {
        this.sealedSnapshot = sealed;
        this.snapshotKeyId = keyId;
    }


    /** 상태 변경을 카드 잠금 아래에서 봉인한다. */
    public void sealCheckoutDraft(String sealed, Long keyId) {
        if (status != OfferStatus.CHOSEN && !(lastChoice && status == OfferStatus.OPEN)) {
            throw new IllegalStateException("product offer is not chosen");
        }
        this.sealedCheckoutDraft = sealed;
        this.checkoutDraftKeyId = keyId;
    }


    /** 이미 한 소식 받기 동의의 결과는 닫힌 마지막 선택 카드에도 남긴다. 부르는 쪽은 동의 기록 말고 다른 값을 바꾸지 않는다. */
    public void sealChoiceConsents(String sealed, Long keyId) {
        if (!lastChoice) {
            throw new IllegalStateException("not a last choice offer");
        }
        this.sealedCheckoutDraft = sealed;
        this.checkoutDraftKeyId = keyId;
    }


    /** 후보 다음에 별도 옵션 단계를 처음 펼칠 때만 새 기한을 쓴다. */
    public void choiceDeadline(Instant deadline) {
        requireOpen();
        if (!lastChoice) {
            throw new IllegalStateException("not a last choice offer");
        }
        expiresAt = deadline;
    }


    /** 수명 안의 열린 카드인가. */
    public boolean openAt(Instant now) {
        return status == OfferStatus.OPEN && now.isBefore(expiresAt);
    }


    /** 화면에 보일 상태다. 수명이 지난 열린 카드는 {@code EXPIRED} 로 보인다. */
    public OfferStatus statusAt(Instant now) {
        return status == OfferStatus.OPEN && !now.isBefore(expiresAt) ? OfferStatus.EXPIRED : status;
    }


    public void choose(String choice) {
        requireOpen();
        this.status = OfferStatus.CHOSEN;
        this.choice = choice;
    }


    /** 사용자가 골랐고 아직 시작한 승인 줄이 없는가. */
    public boolean awaitingCheckout() {
        return status == OfferStatus.CHOSEN && actionId == null;
    }


    /** 이 카드가 연 승인 줄을 적는다. 카드 줄을 잠근 트랜잭션에서 부른다. */
    public void attach(Long actionId) {
        if (!awaitingCheckout()) {
            throw new IllegalStateException("product offer is not awaiting checkout");
        }
        this.actionId = actionId;
    }


    /** 결제 전에 중단된 시도의 기록은 보존하고 새 개정이 승인되기를 기다린다. */
    public void reopenAfterPaymentChanged(Long previousActionId) {
        if (status != OfferStatus.CHOSEN || !Objects.equals(actionId, previousActionId)) {
            throw new IllegalStateException("product offer attempt changed");
        }
        this.actionId = null;
    }


    public void cancel() {
        requireOpen();
        this.status = OfferStatus.CANCELLED;
    }


    /**
     * 하위 작업을 그만두거나 다시 할 때 그 하위 작업의 카드를 끝낸다(docs/features/connectors/purchase-flow/design.md 의 「그만두기와 다시 하기의 카드
     * 정리」). 열린 카드(수명과 상관없이), 시간이 지난 카드, 고른 뒤 승인 줄이 없는 카드를 {@code CANCELLED} 로 바꾼다. 이미 끝난 카드와 승인 줄이 있는 카드는
     * 그대로 둔다. 승인 줄은 하위 작업 정리가 따로 끝낸다.
     *
     * @return 바꿨다
     */
    public boolean closeForStop() {
        if (status == OfferStatus.OPEN || status == OfferStatus.EXPIRED || awaitingCheckout()) {
            this.status = OfferStatus.CANCELLED;
            return true;
        }
        return false;
    }


    /**
     * 시간이 지난 카드의 다시 찾기를 적는다. 시간이 지났는지는 부르는 쪽이 수명과 구매 승인 개정으로 판정한다.
     *
     * @param choice 누른 시각 {@code retried_at} 을 더한 고른 값 JSON. 고르지 않은 카드면 그 키 하나만 있다
     */
    public void retry(String choice) {
        if (status != OfferStatus.OPEN && status != OfferStatus.EXPIRED && status != OfferStatus.CHOSEN) {
            throw new IllegalStateException("product offer cannot be retried");
        }
        this.status = OfferStatus.RETRIED;
        this.choice = choice;
    }


    /**
     * 거둔 마지막 선택 카드에, 거둔 뒤에 알게 된 사실을 더한다.
     *
     * @param choice {@link #retry} 가 남긴 JSON 에 키를 더한 것
     */
    public void noteAfterRetry(String choice) {
        if (!lastChoice || status != OfferStatus.RETRIED) {
            throw new IllegalStateException("product offer is not a retried last choice");
        }
        this.choice = choice;
    }


    public void expire() {
        requireOpen();
        this.status = OfferStatus.EXPIRED;
    }


    /**
     * 수명 안의 열린 카드를 접는다. 이미 고르거나 취소했거나 수명이 지났으면 줄을 그대로 둔다.
     */
    public void foldIfOpen(Instant now) {
        if (openAt(now)) {
            this.status = OfferStatus.FOLDED;
        }
    }


    private void requireOpen() {
        if (status != OfferStatus.OPEN) {
            throw new IllegalStateException("product offer is not open");
        }
    }
}
