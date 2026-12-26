package com.bifos.assistant.user.domain.entity;

import com.bifos.assistant.user.domain.type.PurchaseStage;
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
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/** 한 사용자의 구매가 한 사이트에서 가장 멀리 간 단계다. 상품, 금액, 주문 번호는 담지 않는다. */
@Entity
@Table(name = "user_purchase_reach", uniqueConstraints = @UniqueConstraint(name = "uk_user_purchase_reach", columnNames = {"user_id", "site"}))
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserPurchaseReach {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 등록 도메인이다. */
    @Column(name = "site", nullable = false, length = 253)
    private String site;

    @Enumerated(EnumType.STRING)
    @Column(name = "stage", nullable = false, length = 16)
    private PurchaseStage stage;

    /** 그 단계에 처음 이른 시각이다. JSON 칸에서 옮긴 줄의 시각을 읽지 못했으면 비어 있다. */
    @Column(name = "reached_at")
    private Instant reachedAt;
}
