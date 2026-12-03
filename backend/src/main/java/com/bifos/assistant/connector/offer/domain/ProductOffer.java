package com.bifos.assistant.connector.offer.domain;

import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.shared.domain.CreatedAtEntity;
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
 * 둔다. 상태는 {@code OPEN} 에서 한 번만 바뀐다. 바꾸는 쪽은 줄을 잠그고 읽는다.
 */
@Entity
@Table(
    name = "product_offer",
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

    @Column(name = "binding_id", nullable = false)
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
    @Column(name = "choice", length = 2048)
    private String choice;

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


    public void seal(String sealed, Long keyId) {
        this.sealedSnapshot = sealed;
        this.snapshotKeyId = keyId;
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


    /** 준비가 승인 줄을 열지 못했다. 같은 카드로 다시 고를 수 있게 되돌린다. */
    public void reopen() {
        if (status != OfferStatus.CHOSEN || actionId != null) {
            throw new IllegalStateException("product offer is not reopenable");
        }
        this.status = OfferStatus.OPEN;
        this.choice = null;
    }


    /** 골랐는데 아직 승인 줄을 적지 못한 카드인가. 앞 고르기가 승인 카드를 열기 전에 끊기면 이 상태로 남고, 다시 고르기가 이어서 연다. */
    public boolean awaitingCheckout() {
        return status == OfferStatus.CHOSEN && actionId == null;
    }


    /**
     * 열린 승인 줄을 적는다. 같은 줄을 다시 적어도 그대로다. 그 사이 다른 고르기가 준비 실패로 카드를 되돌렸어도 승인 줄은 이미 있으므로
     * 고른 상태로 적는다. 다른 승인 줄은 받지 않는다.
     */
    public void settle(Long actionId, String choice) {
        if (this.actionId != null) {
            if (!this.actionId.equals(actionId)) {
                throw new IllegalStateException("product offer action already attached");
            }
            return;
        }
        this.status = OfferStatus.CHOSEN;
        this.choice = choice;
        this.actionId = actionId;
    }


    public void cancel() {
        requireOpen();
        this.status = OfferStatus.CANCELLED;
    }


    public void expire() {
        requireOpen();
        this.status = OfferStatus.EXPIRED;
    }


    private void requireOpen() {
        if (status != OfferStatus.OPEN) {
            throw new IllegalStateException("product offer is not open");
        }
    }
}
